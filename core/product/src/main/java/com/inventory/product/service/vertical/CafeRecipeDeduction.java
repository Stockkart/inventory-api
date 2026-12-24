package com.inventory.product.service.vertical;

import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.util.PurchaseItemRefs;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.Decimal128;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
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

  private final MongoTemplate mongoTemplate;
  private final MongoTx mongoTx;

  public CafeRecipeDeduction(MongoTemplate mongoTemplate, MongoTx mongoTx) {
    this.mongoTemplate = mongoTemplate;
    this.mongoTx = mongoTx;
  }

  /** Deducts one bill; true when this call took stock (false: already done, or nothing to do). */
  public boolean deductBill(String shopId, String purchaseId) {
    return mongoTx.run(MongoTx.RECIPE_DEDUCTION, shopId, () -> deduct(shopId, purchaseId));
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
        exact.merge(line.getProductId(), count.multiply(BigDecimal.valueOf(line.getQuantity())), BigDecimal::add);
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
        int needed = amount.setScale(0, RoundingMode.HALF_UP).intValueExact();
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
      Inventory lot = lotById.get(take.getLotId());
      Update update = new Update().inc("currentBaseCount", -take.getQuantity());
      if (lot.getCurrentCount() != null) {
        BigDecimal display = BigDecimal.valueOf(take.getQuantity())
            .divide(BigDecimal.valueOf(factorByProduct.getOrDefault(take.getProductId(), 1)), 4, RoundingMode.HALF_UP);
        update.inc("currentCount", new Decimal128(display.negate()));
      }
      long matched = mongoTemplate.updateFirst(
          Query.query(Criteria.where("_id").is(take.getLotId()).and("shopId").is(shopId)
              .and("currentBaseCount").gte(take.getQuantity())),
          update, Inventory.class).getMatchedCount();
      if (matched != 1) {
        // changed since it was read (outside a transaction); fail so the transaction rolls back and the next bill retries
        throw new IllegalStateException("Lot " + take.getLotId() + " changed while taking recipe stock for bill " + purchaseId);
      }
    }
    markDeducted(shopId, purchaseId);
    log.info("Recipe stock for bill {} in shop {}: {} ingredients, {} lots, {} without a recipe",
        purchaseId, shopId, lines.size(), takes.size(), missing.size());
    return true;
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
