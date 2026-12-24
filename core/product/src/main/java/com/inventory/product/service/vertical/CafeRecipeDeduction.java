package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.util.PurchaseItemRefs;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Takes a completed cafe bill's recipe estimate off ingredient stock, at most once per bill.
 *
 * <p>One bill is one {@link MongoTx} flow: the consumption record (id = bill id, so a second
 * insert is impossible), one {@code $inc} per lot, then the bill's {@code stockDeducted} mark. The
 * record is written first, so with transactions off a failure part-way under-deducts (a count
 * corrects it) and never deducts twice. Stock only: {@code currentBaseCount} / {@code
 * currentCount} move, {@code soldBaseCount} and every money field stay as they are. Short stock
 * takes the lots to 0 and records the shortfall; it never throws.
 */
@Slf4j
@Service
public class CafeRecipeDeduction {

  /** How far back the next bill looks for bills whose deduction did not happen. */
  static final Duration RETRY_WINDOW = Duration.ofDays(2);
  /** Bills finished per catch-up, oldest first. */
  static final int BATCH = 50;
  /** A bill that failed this many times is left out of the catch-up (it would block the bills behind it). */
  static final int MAX_ATTEMPTS = 3;
  /** The turn key prefix of every ingredient-lot writer (recipe use, throw away, counts): never the sale's own. */
  static final String LOCK_PREFIX = "recipe:";
  private static final BigDecimal MAX_AMOUNT = BigDecimal.valueOf(Integer.MAX_VALUE);

  private final MongoTemplate mongoTemplate;
  private final MongoTx mongoTx;

  public CafeRecipeDeduction(MongoTemplate mongoTemplate, MongoTx mongoTx) {
    this.mongoTemplate = mongoTemplate;
    this.mongoTx = mongoTx;
  }

  /**
   * Runs after each completed cafe bill, on another thread: deducts every completed menu bill of
   * the shop sold in the last {@link #RETRY_WINDOW} and after its first recipe that is not yet
   * marked, oldest first. The bill that triggered it is one of them, so earlier failures are
   * finished before it. Never throws: a failure is logged and the next bill tries again.
   */
  @Async
  public void catchUp(String shopId) {
    finishPending(shopId);
  }

  /**
   * {@link #catchUp} on the caller's thread: a stock count runs it before reading or changing
   * stock, so a bill sold before the count is never taken again after it. Never throws.
   */
  public void finishPending(String shopId) {
    if (MongoTx.inTransaction()) {
      // the executor ran this on the bill's own thread (queue full): leave it to the next bill
      log.warn("Recipe stock for shop {} left for the next bill (ran inside the sale's transaction)", shopId);
      return;
    }
    try {
      CafeRecipeCutoff cutoff = mongoTemplate.findById(shopId, CafeRecipeCutoff.class);
      if (cutoff == null || cutoff.getFirstRecipeAt() == null) {
        return; // no recipe ever saved: nothing to take
      }
      Instant window = Instant.now().minus(RETRY_WINDOW);
      Instant from = cutoff.getFirstRecipeAt().isAfter(window) ? cutoff.getFirstRecipeAt() : window;
      Query pending = Query.query(Criteria.where("shopId").is(shopId)
              .and("status").is(PurchaseStatus.COMPLETED)
              .and("soldAt").gte(from)
              .and("stockDeducted").ne(true)
              .and("items.sellMode").is("menu")
              .and("recipeAttempts").not().gte(MAX_ATTEMPTS))
          .with(Sort.by(Sort.Direction.ASC, "soldAt"))
          .limit(BATCH);
      pending.fields().include("_id");
      for (Purchase bill : mongoTemplate.find(pending, Purchase.class)) {
        try {
          deductBill(shopId, bill.getId());
        } catch (BaseException e) {
          if (e.getErrorCode() != ErrorCode.SERVICE_BUSY) {
            failed(shopId, bill.getId(), e);
            continue;
          }
          // another stock writer holds the shop's turn: not this bill's fault, so not an attempt
          log.warn("Recipe stock for shop {} left for the next bill (turn busy)", shopId);
          return;
        } catch (RuntimeException e) {
          failed(shopId, bill.getId(), e);
        }
      }
    } catch (RuntimeException e) {
      log.error("Recipe stock catch-up for shop {} failed; the next bill retries it: {}", shopId, e.getMessage(), e);
    }
  }

  private void failed(String shopId, String billId, RuntimeException e) {
    log.error("Recipe stock for bill {} in shop {} failed; the next bill retries it (at most {} tries): {}",
        billId, shopId, MAX_ATTEMPTS, e.getMessage(), e);
    countAttempt(shopId, billId);
  }

  /** Deducts one bill; true when this call took stock (false: already done, or nothing to do). */
  public boolean deductBill(String shopId, String purchaseId) {
    // its own turn key: never queue a sale behind recipe work (bill completion takes the bare shop id)
    return mongoTx.run(MongoTx.RECIPE_DEDUCTION, LOCK_PREFIX + shopId, () -> deduct(shopId, purchaseId));
  }

  private boolean deduct(String shopId, String purchaseId) {
    if (mongoTemplate.exists(Query.query(Criteria.where("_id").is(purchaseId)), CafeRecipeConsumption.class)) {
      markDeducted(shopId, purchaseId); // a bill whose mark was lost (or written over): record only the mark
      return false;
    }
    Purchase bill = mongoTemplate.findOne(
        Query.query(Criteria.where("_id").is(purchaseId).and("shopId").is(shopId)), Purchase.class);
    if (bill == null || bill.getStatus() != PurchaseStatus.COMPLETED) {
      return false;
    }

    Map<String, BigDecimal> plates = platesByTarget(bill.getItems());
    Map<String, CafeRecipe> recipes = new HashMap<>();
    if (!plates.isEmpty()) {
      for (CafeRecipe r : mongoTemplate.find(
          Query.query(Criteria.where("shopId").is(shopId).and("target").in(new ArrayList<>(plates.keySet()))),
          CafeRecipe.class)) {
        recipes.put(r.getTarget(), r);
      }
    }
    List<String> missing = new ArrayList<>();
    Map<String, BigDecimal> exact = new LinkedHashMap<>();
    plates.forEach((target, count) -> {
      CafeRecipe recipe = recipes.get(target);
      if (recipe == null) {
        missing.add(target);
        return;
      }
      if (recipe.getLines() == null) {
        return;
      }
      for (CafeRecipe.Line line : recipe.getLines()) {
        BigDecimal amount = count.multiply(BigDecimal.valueOf(line.getQuantity()));
        // clamped so a huge amount (old data, many plates) can never overflow the whole-number counts
        exact.merge(line.getProductId(), amount.min(MAX_AMOUNT), (a, b) -> a.add(b).min(MAX_AMOUNT));
      }
    });

    List<CafeRecipeConsumption.Line> lines = new ArrayList<>();
    List<CafeRecipeConsumption.LotTake> takes = new ArrayList<>();
    Map<String, Inventory> lotById = new HashMap<>();
    Map<String, Integer> factorByProduct = new HashMap<>();
    if (!exact.isEmpty()) {
      List<String> productIds = new ArrayList<>(exact.keySet());
      Map<String, List<Inventory>> lotsByProduct = new HashMap<>();
      for (Inventory lot : mongoTemplate.find(
          Query.query(Criteria.where("shopId").is(shopId).and("productId").in(productIds)
              .and("currentBaseCount").gt(0)),
          Inventory.class)) {
        lotById.put(lot.getId(), lot);
        lotsByProduct.computeIfAbsent(lot.getProductId(), k -> new ArrayList<>()).add(lot);
      }
      for (Product p : mongoTemplate.find(
          Query.query(Criteria.where("shopId").is(shopId).and("_id").in(productIds)), Product.class)) {
        if (p.getUnitConversions() != null && p.getUnitConversions().getFactor() != null
            && p.getUnitConversions().getFactor() > 0) {
          factorByProduct.put(p.getId(), p.getUnitConversions().getFactor());
        }
      }
      exact.forEach((productId, amount) -> {
        int needed = amount.min(MAX_AMOUNT).setScale(0, RoundingMode.HALF_UP).intValueExact();
        IngredientLots.Allocation a = IngredientLots.allocate(lotsByProduct.getOrDefault(productId, List.of()), needed);
        CafeRecipeConsumption.Line line = new CafeRecipeConsumption.Line();
        line.setProductId(productId);
        line.setExpected(needed);
        line.setDeducted(a.deducted());
        line.setShortfall(a.shortfall());
        lines.add(line);
        for (IngredientLots.Take t : a.takes()) {
          CafeRecipeConsumption.LotTake take = new CafeRecipeConsumption.LotTake();
          take.setLotId(t.lotId());
          take.setProductId(productId);
          take.setQuantity(t.quantity());
          takes.add(take);
        }
      });
    }

    CafeRecipeConsumption record = new CafeRecipeConsumption();
    record.setId(purchaseId);
    record.setShopId(shopId);
    record.setPurchaseId(purchaseId);
    record.setSoldAt(bill.getSoldAt());
    record.setLines(lines);
    record.setLots(takes);
    record.setMissingTargets(missing);
    record.setCreatedAt(Instant.now());
    mongoTemplate.insert(record);

    for (CafeRecipeConsumption.LotTake take : takes) {
      IngredientStock.change(mongoTemplate, shopId, lotById.get(take.getLotId()), -take.getQuantity(),
          factorByProduct.getOrDefault(take.getProductId(), 1), "recipe stock for bill " + purchaseId);
    }
    markDeducted(shopId, purchaseId);
    log.info("Recipe stock for bill {} in shop {}: {} ingredients, {} lots, {} without a recipe",
        purchaseId, shopId, lines.size(), takes.size(), missing.size());
    return true;
  }

  private void countAttempt(String shopId, String purchaseId) {
    try {
      mongoTemplate.updateFirst(
          Query.query(Criteria.where("_id").is(purchaseId).and("shopId").is(shopId)),
          new Update().inc("recipeAttempts", 1),
          Purchase.class);
    } catch (RuntimeException e) {
      log.error("Could not count the failed recipe attempt of bill {}: {}", purchaseId, e.getMessage());
    }
  }

  private void markDeducted(String shopId, String purchaseId) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(purchaseId).and("shopId").is(shopId)),
        new Update().set("stockDeducted", true),
        Purchase.class);
  }

  /** Plates per recipe target over the bill's cooked menu lines (stock lines take their own lot). */
  static Map<String, BigDecimal> platesByTarget(List<PurchaseItem> items) {
    Map<String, BigDecimal> plates = new LinkedHashMap<>();
    if (items == null) {
      return plates;
    }
    for (PurchaseItem item : items) {
      if (item == null || !"menu".equalsIgnoreCase(item.getSellMode())
          || item.getQuantity() == null || item.getQuantity().signum() <= 0) {
        continue;
      }
      PurchaseItemRefs.normalize(item);
      for (String target : CafeRecipeTargets.ofLine(item.getSellableRef())) {
        plates.merge(target, item.getQuantity(), BigDecimal::add);
      }
    }
    return plates;
  }
}
