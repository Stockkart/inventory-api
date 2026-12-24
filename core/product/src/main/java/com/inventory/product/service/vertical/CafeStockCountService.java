package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.CafeWaste;
import com.inventory.product.domain.model.IngredientLotChange;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.SaveCafeStockCountRequest;
import com.inventory.product.rest.dto.response.CafeStockCountResponse;
import com.inventory.product.rest.dto.response.CafeStockReportResponse;
import com.inventory.product.rest.dto.response.CafeStockSheetResponse;
import com.inventory.user.api.ShopPermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Stock counts, for the owner, a manager or an admin only (the rule {@code
 * RbacService.requireStockCorrectionApproval} uses, with its own message). Saving applies {@code
 * counted - systemAtEntry} to current stock as a relative change, so sales between entry and save
 * are kept, and records it as loss (negative = found extra). A loss is taken earliest expiry
 * first ({@link IngredientLots}); found stock goes to {@link IngredientLots#forFoundStock}. One
 * {@link MongoTx} flow per count; the id {@code <shopId>|<requestId>} applies a repeat once.
 */
@Slf4j
@Service
public class CafeStockCountService {

  static final int MAX_LINES = 500;
  static final int LIST_LIMIT = 20;
  private static final long REPORT_MAX_MS = 10_000;

  private final MongoTemplate mongoTemplate;
  private final MongoTx mongoTx;
  private final ShopPermissions permissions;
  private final CafeRecipeDeduction deduction;
  private final ShopRepository shops;

  public CafeStockCountService(MongoTemplate mongoTemplate, MongoTx mongoTx, ShopPermissions permissions,
      CafeRecipeDeduction deduction, ShopRepository shops) {
    this.mongoTemplate = mongoTemplate;
    this.mongoTx = mongoTx;
    this.permissions = permissions;
    this.deduction = deduction;
    this.shops = shops;
  }

  /** The ingredients the shop's recipes use, by name, with system stock now. */
  public CafeStockSheetResponse sheet(String shopId, String userId) {
    requireCafeManager(shopId, userId);
    deduction.finishPending(shopId); // bills already sold must be off stock before the owner sees it
    Query recipes = Query.query(Criteria.where("shopId").is(shopId));
    recipes.fields().include("lines.productId");
    Set<String> ids = new LinkedHashSet<>();
    for (CafeRecipe r : mongoTemplate.find(recipes, CafeRecipe.class)) {
      if (r.getLines() != null) {
        r.getLines().forEach(l -> ids.add(l.getProductId()));
      }
    }
    List<CafeStockSheetResponse.Line> lines = new ArrayList<>();
    if (!ids.isEmpty()) {
      Map<String, List<Inventory>> lots = lotsByProduct(shopId, ids, false);
      for (Product p : products(shopId, ids)) {
        CafeStockSheetResponse.Line line = new CafeStockSheetResponse.Line();
        line.setProductId(p.getId());
        line.setName(p.getName());
        line.setBaseUnit(p.getBaseUnit());
        line.setSystemStock(IngredientStock.stock(lots.getOrDefault(p.getId(), List.of())));
        lines.add(line);
      }
      lines.sort(Comparator.comparing(CafeStockSheetResponse.Line::getName,
          Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
    }
    CafeStockSheetResponse out = new CafeStockSheetResponse();
    out.setLines(lines);
    return out;
  }

  /** Saves a count and applies each line's difference to current stock. */
  public CafeStockCountResponse save(String shopId, String userId, SaveCafeStockCountRequest request) {
    requireCafeManager(shopId, userId);
    if (request == null || request.getLines() == null || request.getLines().isEmpty()) {
      throw new ValidationException("Enter at least one counted ingredient");
    }
    String requestId = IngredientStock.requestId(request.getRequestId());
    if (request.getLines().size() > MAX_LINES) {
      throw new ValidationException("A count can have at most " + MAX_LINES + " ingredients");
    }
    List<CafeStockCount.Line> lines = new ArrayList<>();
    Set<String> ids = new LinkedHashSet<>();
    for (SaveCafeStockCountRequest.Line in : request.getLines()) {
      if (in == null || !StringUtils.hasText(in.getProductId())) {
        throw new ValidationException("Every counted line needs an ingredient");
      }
      String productId = in.getProductId().trim();
      if (!ids.add(productId)) {
        throw new ValidationException("An ingredient is counted twice; keep one line with the total");
      }
      CafeStockCount.Line line = new CafeStockCount.Line();
      line.setProductId(productId);
      line.setSystemAtEntry(IngredientStock.whole(in.getSystemAtEntry(), 0,
          "Reload the count sheet: the system stock of a line is missing"));
      line.setCounted(IngredientStock.whole(in.getCounted(), 0,
          "Enter each counted amount as a whole number of 0 or more (in the ingredient's unit)"));
      lines.add(line);
    }
    Map<String, Product> products = new HashMap<>();
    products(shopId, ids).forEach(p -> products.put(p.getId(), p));
    for (CafeStockCount.Line line : lines) {
      Product p = products.get(line.getProductId());
      if (p == null) {
        throw new ValidationException("An ingredient was not found in this shop. Reload the count sheet.");
      }
      line.setProductName(p.getName());
      line.setBaseUnit(p.getBaseUnit());
    }

    String id = shopId + "|" + requestId;
    deduction.finishPending(shopId); // and again: a bill deducted after this count would be taken twice
    CafeStockCount saved;
    try {
      // the recipe turn key: lot writers take turns among themselves, a sale never waits for a count
      saved = mongoTx.run(MongoTx.STOCK_COUNT, CafeRecipeDeduction.LOCK_PREFIX + shopId,
          () -> apply(shopId, userId, id, requestId, lines, products));
    } catch (DuplicateKeyException e) {
      // the same count saved at the same moment by another call: that one counts
      saved = mongoTemplate.findById(id, CafeStockCount.class);
      if (saved == null) {
        throw e;
      }
    }
    if (!sameLines(saved.getLines(), lines)) {
      throw new BaseException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
          "This count was already saved with different amounts. Reload the count sheet and count again.");
    }
    return toResponse(saved);
  }

  /** Same ingredients, stock at entry and counted amounts, in the same order. */
  private static boolean sameLines(List<CafeStockCount.Line> stored, List<CafeStockCount.Line> asked) {
    if (stored == null || stored.size() != asked.size()) {
      return false;
    }
    for (int i = 0; i < asked.size(); i++) {
      CafeStockCount.Line a = stored.get(i);
      CafeStockCount.Line b = asked.get(i);
      if (!b.getProductId().equals(a.getProductId()) || a.getSystemAtEntry() != b.getSystemAtEntry()
          || a.getCounted() != b.getCounted()) {
        return false;
      }
    }
    return true;
  }

  private CafeStockCount apply(String shopId, String userId, String id, String requestId,
      List<CafeStockCount.Line> lines, Map<String, Product> products) {
    CafeStockCount existing = mongoTemplate.findById(id, CafeStockCount.class);
    if (existing != null) {
      return existing; // a repeat of a count already applied
    }
    Map<String, List<Inventory>> lotsByProduct = lotsByProduct(shopId, products.keySet(), true);
    Map<String, Inventory> lotById = new HashMap<>();
    lotsByProduct.values().forEach(ls -> ls.forEach(l -> lotById.put(l.getId(), l)));
    for (CafeStockCount.Line line : lines) {
      List<Inventory> lots = lotsByProduct.getOrDefault(line.getProductId(), List.of());
      int difference = line.getCounted() - line.getSystemAtEntry();
      line.setSystemAtSave(IngredientStock.stock(lots));
      line.setLoss(-difference);
      List<IngredientLotChange> changes = new ArrayList<>();
      if (difference < 0) {
        IngredientLots.Allocation taken = IngredientLots.allocate(lots, -difference);
        taken.takes().forEach(t -> changes.add(new IngredientLotChange(t.lotId(), -t.quantity())));
        line.setApplied(-taken.deducted()); // smaller than the loss when less stock was left
      } else if (difference > 0) {
        Inventory lot = IngredientLots.forFoundStock(lots);
        if (lot == null) {
          throw new ValidationException(line.getProductName() + " has never been received, so a count cannot add"
              + " stock to it. Receive it through a purchase first, then count again.");
        }
        changes.add(new IngredientLotChange(lot.getId(), difference));
        line.setApplied(difference);
      }
      line.setLots(changes);
    }
    CafeStockCount count = new CafeStockCount();
    count.setId(id);
    count.setShopId(shopId);
    count.setRequestId(requestId);
    count.setUserId(userId);
    count.setCountedAt(Instant.now());
    count.setLines(lines);
    mongoTemplate.insert(count); // first: with transactions off a failure under-applies, never twice
    for (CafeStockCount.Line line : lines) {
      int factor = IngredientStock.factor(products.get(line.getProductId()));
      for (IngredientLotChange change : line.getLots()) {
        IngredientStock.change(mongoTemplate, shopId, lotById.get(change.getLotId()), change.getChange(), factor,
            "stock count " + id);
      }
    }
    log.info("Stock count {} in shop {} by {}: {} lines", id, shopId, userId, lines.size());
    return count;
  }

  /** The shop's latest counts, newest first. */
  public List<CafeStockCountResponse> list(String shopId, String userId) {
    requireCafeManager(shopId, userId);
    Query q = Query.query(Criteria.where("shopId").is(shopId))
        .with(Sort.by(Sort.Direction.DESC, "countedAt"))
        .limit(LIST_LIMIT);
    return mongoTemplate.find(q, CafeStockCount.class).stream().map(CafeStockCountService::toResponse).toList();
  }

  /** Per ingredient between two counts: received, recipe estimate, thrown away and loss. */
  public CafeStockReportResponse report(String shopId, String userId, String fromId, String toId) {
    requireCafeManager(shopId, userId);
    if (!StringUtils.hasText(fromId) || !StringUtils.hasText(toId)) {
      throw new ValidationException("Choose the two counts to compare");
    }
    Map<String, CafeStockCount> picked = new HashMap<>();
    mongoTemplate.find(Query.query(Criteria.where("shopId").is(shopId).and("_id").in(List.of(fromId, toId))),
        CafeStockCount.class).forEach(c -> picked.put(c.getId(), c));
    CafeStockCount opening = picked.get(fromId);
    CafeStockCount closing = picked.get(toId);
    if (opening == null || closing == null) {
      throw new ResourceNotFoundException("Stock count", "id", opening == null ? fromId : toId);
    }
    Instant from = opening.getCountedAt();
    Instant to = closing.getCountedAt();
    if (from == null || to == null || !from.isBefore(to)) {
      throw new ValidationException("Choose an earlier count first and a later count second");
    }
    List<CafeStockCount> later = mongoTemplate.find(
        Query.query(Criteria.where("shopId").is(shopId).and("countedAt").gt(from).lte(to))
            .with(Sort.by(Sort.Direction.ASC, "countedAt")),
        CafeStockCount.class);
    List<String> ids = new ArrayList<>(CafeStockReport.productIds(opening, later));
    Map<String, Product> products = new HashMap<>();
    Map<String, Integer> received = new HashMap<>();
    Map<String, Integer> recipe = new HashMap<>();
    Map<String, Integer> thrownAway = new HashMap<>();
    if (!ids.isEmpty()) {
      products(shopId, ids).forEach(p -> products.put(p.getId(), p));
      Document window = new Document("$gt", Date.from(from)).append("$lte", Date.from(to));
      // lots received in the window (received date, else created)
      sum(Inventory.class, received, List.of(
          new Document("$match", new Document("shopId", shopId).append("productId", new Document("$in", ids))
              .append("$or", List.of(new Document("receivedDate", window),
                  new Document("receivedDate", null).append("createdAt", window)))),
          new Document("$group", new Document("_id", "$productId")
              .append("total", new Document("$sum", "$receivedBaseCount")))));
      sum(CafeRecipeConsumption.class, recipe, List.of(
          new Document("$match", new Document("shopId", shopId).append("soldAt", window)
              .append("lines.productId", new Document("$in", ids))),
          new Document("$unwind", "$lines"),
          new Document("$match", new Document("lines.productId", new Document("$in", ids))),
          new Document("$group", new Document("_id", "$lines.productId")
              .append("total", new Document("$sum", "$lines.expected")))));
      sum(CafeWaste.class, thrownAway, List.of(
          new Document("$match", new Document("shopId", shopId).append("createdAt", window)
              .append("productId", new Document("$in", ids))),
          new Document("$group", new Document("_id", "$productId")
              .append("total", new Document("$sum", "$quantity")))));
    }
    CafeStockReportResponse out = new CafeStockReportResponse();
    out.setFromCountId(fromId);
    out.setToCountId(toId);
    out.setFrom(from);
    out.setTo(to);
    out.setLines(CafeStockReport.rows(opening, later, products, received, recipe, thrownAway));
    return out;
  }

  private void sum(Class<?> collection, Map<String, Integer> into, List<Document> pipeline) {
    for (Document d : mongoTemplate.getCollection(mongoTemplate.getCollectionName(collection))
        .aggregate(pipeline).maxTime(REPORT_MAX_MS, TimeUnit.MILLISECONDS)) {
      Object total = d.get("total");
      into.put(d.getString("_id"), total instanceof Number n ? n.intValue() : 0);
    }
  }

  void requireCafeManager(String shopId, String userId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    if (!permissions.hasManagerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the owner or a manager can count stock");
    }
    IngredientStock.requireCafe(shops, shopId);
  }

  List<Product> products(String shopId, Collection<String> ids) {
    return mongoTemplate.find(
        Query.query(Criteria.where("shopId").is(shopId).and("_id").in(new ArrayList<>(ids))), Product.class);
  }

  /** The products' lots with a base count; {@code withEmpty} keeps lots at 0 (a found extra may go there). */
  private Map<String, List<Inventory>> lotsByProduct(String shopId, Collection<String> ids, boolean withEmpty) {
    Criteria where = Criteria.where("shopId").is(shopId).and("productId").in(new ArrayList<>(ids));
    where = withEmpty ? where.and("currentBaseCount").gte(0) : where.and("currentBaseCount").gt(0);
    Map<String, List<Inventory>> out = new HashMap<>();
    for (Inventory lot : mongoTemplate.find(Query.query(where), Inventory.class)) {
      out.computeIfAbsent(lot.getProductId(), k -> new ArrayList<>()).add(lot);
    }
    return out;
  }

  static CafeStockCountResponse toResponse(CafeStockCount c) {
    CafeStockCountResponse out = new CafeStockCountResponse();
    out.setId(c.getId());
    out.setUserId(c.getUserId());
    out.setCountedAt(c.getCountedAt());
    List<CafeStockCountResponse.Line> lines = new ArrayList<>();
    if (c.getLines() != null) {
      for (CafeStockCount.Line l : c.getLines()) {
        CafeStockCountResponse.Line line = new CafeStockCountResponse.Line();
        line.setProductId(l.getProductId());
        line.setProductName(l.getProductName());
        line.setBaseUnit(l.getBaseUnit());
        line.setSystemAtEntry(l.getSystemAtEntry());
        line.setSystemAtSave(l.getSystemAtSave());
        line.setCounted(l.getCounted());
        line.setLoss(l.getLoss());
        line.setApplied(l.getApplied());
        lines.add(line);
      }
    }
    out.setLines(lines);
    return out;
  }
}
