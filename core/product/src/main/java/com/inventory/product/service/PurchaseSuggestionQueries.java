package com.inventory.product.service;

import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.CafeWaste;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Refund;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.service.api.ShopRateRulesPortImpl;
import com.inventory.product.util.PurchaseItemRefs;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * The reads behind the Restock page: four round trips to MongoDB, made one after the other, so a
 * request never holds more than one pooled connection at a time.
 *
 * <ol>
 *   <li>sales of the look-back, added up inside MongoDB to one row per lot and 30-day block;
 *   <li>refunds of the look-back, each with the sale it reverses (few rows: refunds are rare);
 *   <li>the shop's lots that hold stock or sold in the look-back, a handful of fields each;
 *   <li>the products of the lots that sold.
 * </ol>
 *
 * <p>Every read has a time limit and is served by an index: {@code purchases {shopId, status,
 * soldAt}}, {@code refunds {shopId, createdAt}}, {@code inventory {shopId, ...}} and {@code _id}.
 * Nothing is read per product, so the cost does not grow with the number of rows on the page.
 */
@Component
public class PurchaseSuggestionQueries {

  /** A runaway aggregation must not hold a pool connection for minutes. */
  static final long MAX_TIME_MS = 15_000;

  /** Rows per reply, so a large shop's lots arrive in few round trips. */
  static final int RESULT_BATCH = 5000;

  /** Fields of a sale line that decide which lot it came from. */
  private static final String[] REF_FIELDS = {"stockRef", "sellableRef", "sellMode", "inventoryId", "menuItemId"};

  /** Those, plus the fields that say how many base units the line sold. */
  private static final String[] LINE_FIELDS = {
    "stockRef", "sellableRef", "sellMode", "inventoryId", "menuItemId", "quantity", "baseQuantity", "unitFactor"
  };

  private final MongoTemplate mongoTemplate;
  private final ProductRepository productRepository;

  public PurchaseSuggestionQueries(MongoTemplate mongoTemplate, ProductRepository productRepository) {
    this.mongoTemplate = mongoTemplate;
    this.productRepository = productRepository;
  }

  /**
   * One lot as the page needs it.
   *
   * @param id the lot's document id
   * @param productId its product; null for a legacy lot with none
   * @param baseCount base units on the shelf; null when the lot only has a legacy count
   * @param legacyCount the pre-base-unit count, for lots without {@code baseCount}
   * @param vendorId who it was bought from; null when it was not entered from a vendor's bill
   * @param pricingId its pricing record, which holds what it cost; null on legacy lots
   * @param batchNo the batch number printed on it; null when none was entered
   */
  public record LotRow(
      String id,
      String productId,
      Integer baseCount,
      BigDecimal legacyCount,
      Instant expiryDate,
      Instant createdAt,
      String vendorId,
      String pricingId,
      String batchNo) {}

  /**
   * What one lot sold in the look-back.
   *
   * @param byBlock base units sold in each 30-day block, newest first
   * @param byWeek the same units in 7-day weeks, newest first, for the sales chart
   * @param lastSoldAt its latest sale; for a lot with no stock left, the day it ran out
   */
  public record LotSales(long[] byBlock, long[] byWeek, Instant lastSoldAt) {}

  /** Units customers returned, bucketed like {@link LotSales} by the date of the sale they reverse. */
  public record Refunded(long[] byBlock, long[] byWeek) {}

  /**
   * Base units sold per lot in each 30-day block since {@code from}, newest block first.
   *
   * <p>Completed sales only, served by the {@code {shopId, status, soldAt}} index. MongoDB adds up
   * the base units itself and sends back one row per lot reference, block and week, some tens of
   * thousands of small rows for a very large shop whatever the number of bills. Which lot a reference means is a rule that lives
   * in Java ({@link PurchaseItemRefs#stockLotId}), applied here once per row. Lines sold from a menu
   * with no stock lot are skipped.
   *
   * @param blockStarts start of each block, newest first; the last one is the start of the window
   * @param now the end of the window; weeks are counted back from it
   */
  public Map<String, LotSales> soldByLot(String shopId, List<Instant> blockStarts, Instant now) {
    Instant from = blockStarts.get(blockStarts.size() - 1);
    Document key = new Document("block", bucketIndex("$soldAt", blockStarts)).append("week", weekIndex("$soldAt", now));
    for (String field : REF_FIELDS) {
      key.append(field, "$items." + field);
    }
    Document lineFields = new Document("soldAt", 1).append("_id", 0);
    for (String field : LINE_FIELDS) {
      lineFields.append("items." + field, 1);
    }
    List<Document> pipeline =
        List.of(
            new Document(
                "$match",
                new Document("shopId", shopId)
                    .append("status", PurchaseStatus.COMPLETED.name())
                    .append("soldAt", new Document("$gte", Date.from(from)))),
            new Document("$project", lineFields),
            new Document("$unwind", "$items"),
            new Document(
                "$group",
                new Document("_id", key)
                    .append("units", new Document("$sum", BASE_UNITS_OF_LINE))
                    .append("last", new Document("$max", "$soldAt"))));

    Map<String, long[]> units = new HashMap<>();
    Map<String, long[]> weekly = new HashMap<>();
    Map<String, Instant> last = new HashMap<>();
    for (Document row :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(Purchase.class))
            .aggregate(pipeline)
            .batchSize(RESULT_BATCH)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      Document k = row.get("_id", Document.class);
      String lotId = lotOf(k);
      int block = k.get("block") instanceof Number n ? n.intValue() : -1;
      if (lotId == null || block < 0 || block >= blockStarts.size()) {
        continue;
      }
      long sold = whole(row.get("units"));
      units.computeIfAbsent(lotId, id -> new long[blockStarts.size()])[block] += sold;
      int week = k.get("week") instanceof Number n ? n.intValue() : -1;
      if (week >= 0 && week < PurchaseSuggestionMath.WEEKS) {
        weekly.computeIfAbsent(lotId, id -> new long[PurchaseSuggestionMath.WEEKS])[week] += sold;
      }
      Instant soldAt = instant(row.get("last"));
      if (soldAt != null) {
        last.merge(lotId, soldAt, (a, b) -> a.isAfter(b) ? a : b);
      }
    }
    Map<String, LotSales> out = new HashMap<>();
    units.forEach(
        (lotId, byBlock) ->
            out.put(
                lotId,
                new LotSales(
                    byBlock,
                    weekly.getOrDefault(lotId, new long[PurchaseSuggestionMath.WEEKS]),
                    last.get(lotId))));
    return out;
  }

  /**
   * Base units customers returned, per lot, counted in the block of the <em>sale</em> they reverse:
   * goods that came back were not demand on the day they were sold. A refund of a sale older than
   * the window is left out, as that sale is.
   *
   * <p>One aggregation: the shop's refunds made since the window began (a refund cannot be older
   * than its sale), each joined to its bill by {@code _id}. The refunded quantity is in the unit
   * the line was sold in; it becomes base units by the line's own ratio, as the refund itself does
   * when it puts the stock back.
   */
  public Map<String, Refunded> refundedByLot(String shopId, List<Instant> blockStarts, Instant now) {
    Instant from = blockStarts.get(blockStarts.size() - 1);
    Document saleFields = new Document("soldAt", 1);
    for (String field : LINE_FIELDS) {
      saleFields.append("items." + field, 1);
    }
    Document saleId =
        new Document(
            "$convert",
            new Document("input", "$purchaseId").append("to", "objectId").append("onError", null).append("onNull", null));
    List<Document> pipeline =
        List.of(
            new Document(
                "$match", new Document("shopId", shopId).append("createdAt", new Document("$gte", Date.from(from)))),
            new Document(
                "$project",
                new Document("_id", 0)
                    .append("purchaseId", 1)
                    .append("refundedItems.inventoryId", 1)
                    .append("refundedItems.quantity", 1)),
            new Document(
                "$lookup",
                new Document("from", mongoTemplate.getCollectionName(Purchase.class))
                    .append("let", new Document("saleId", saleId))
                    .append(
                        "pipeline",
                        List.of(
                            new Document(
                                "$match", new Document("$expr", new Document("$eq", List.of("$_id", "$$saleId")))),
                            new Document("$project", saleFields)))
                    .append("as", "sale")));

    Map<String, Refunded> out = new HashMap<>();
    for (Document refund :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(Refund.class))
            .aggregate(pipeline)
            .batchSize(RESULT_BATCH)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      List<Document> sales = refund.getList("sale", Document.class, List.of());
      if (sales.isEmpty()) {
        continue;
      }
      Document sale = sales.get(0);
      Instant soldAt = instant(sale.get("soldAt"));
      int block = blockOf(soldAt, blockStarts);
      if (block < 0) {
        continue;
      }
      int week = weekOf(soldAt, now);
      List<Document> lines = sale.getList("items", Document.class, List.of());
      for (Document returned : refund.getList("refundedItems", Document.class, List.of())) {
        String lotId = returned.getString("inventoryId");
        int quantity = returned.get("quantity") instanceof Number n ? n.intValue() : 0;
        if (!StringUtils.hasText(lotId) || quantity <= 0) {
          continue;
        }
        Document line = lines.stream().filter(l -> lotId.equals(lotOf(l))).findFirst().orElse(null);
        long units = refundedBaseQuantity(line, quantity);
        Refunded refunded =
            out.computeIfAbsent(
                lotId, id -> new Refunded(new long[blockStarts.size()], new long[PurchaseSuggestionMath.WEEKS]));
        refunded.byBlock()[block] += units;
        if (week >= 0) {
          refunded.byWeek()[week] += units;
        }
      }
    }
    return out;
  }

  /**
   * One stock count line: what the count took off stock ({@code -applied}; negative = extra found).
   *
   * @param lotIds the lots it moved
   */
  public record CountLoss(String productId, Instant countedAt, long loss, List<String> lotIds) {}

  /**
   * Ingredient use that is not a sale (cafe Parts 3 and 4).
   *
   * @param byLot what recipes and throw-aways took off each lot, bucketed like {@link LotSales}
   * @param counts every stock count line since the date asked for, oldest first
   */
  public record Usage(Map<String, LotSales> byLot, List<CountLoss> counts) {
    public static final Usage NONE = new Usage(Map.of(), List.of());
  }

  /**
   * Real use of the look-back that is not a sale, in three reads: what recipes took off each lot
   * ({@code cafe_recipe_consumptions} lot takes, whose sum is the {@code deducted} amount, never the
   * shortfall), what throw-aways took ({@code cafe_waste} lot takes), both summed inside MongoDB per
   * lot, block and week; and the stock count lines since {@code countsSince}, which the caller
   * spreads over the days each loss built up. Served by {@code {shopId, soldAt}}, {@code {shopId,
   * createdAt}} and {@code {shopId, countedAt}}. Only a cafe has these records: any other shop gets
   * {@link Usage#NONE} without reading them.
   */
  public Usage usage(String shopId, List<Instant> blockStarts, Instant now, Instant countsSince) {
    if (!isCafe(shopId)) {
      return Usage.NONE;
    }
    Map<String, long[]> units = new HashMap<>();
    Map<String, long[]> weekly = new HashMap<>();
    Map<String, Instant> last = new HashMap<>();
    addLotUse(CafeRecipeConsumption.class, "$soldAt", "$lots.quantity", shopId, blockStarts, now, units, weekly, last);
    addLotUse(CafeWaste.class, "$createdAt", new Document("$multiply", List.of(-1, "$lots.change")), shopId,
        blockStarts, now, units, weekly, last);
    Map<String, LotSales> byLot = new HashMap<>();
    units.forEach((lotId, byBlock) -> byLot.put(lotId, new LotSales(byBlock,
        weekly.getOrDefault(lotId, new long[PurchaseSuggestionMath.WEEKS]), last.get(lotId))));

    List<CountLoss> counts = new ArrayList<>();
    for (Document count :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(CafeStockCount.class))
            .find(new Document("shopId", shopId).append("countedAt", new Document("$gte", Date.from(countsSince))))
            .projection(new Document("countedAt", 1).append("lines.productId", 1).append("lines.applied", 1)
                .append("lines.lots.lotId", 1))
            .sort(new Document("countedAt", 1))
            .batchSize(RESULT_BATCH)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      Instant countedAt = instant(count.get("countedAt"));
      for (Document line : count.getList("lines", Document.class, List.of())) {
        String productId = text(line.get("productId"));
        if (productId == null || countedAt == null) {
          continue;
        }
        List<String> lotIds = new ArrayList<>();
        for (Document lot : line.getList("lots", Document.class, List.of())) {
          if (text(lot.get("lotId")) != null) {
            lotIds.add(lot.getString("lotId"));
          }
        }
        long applied = line.get("applied") instanceof Number n ? n.longValue() : 0;
        counts.add(new CountLoss(productId, countedAt, -applied, lotIds));
      }
    }
    return new Usage(byLot, counts);
  }

  /** One by-id read of the vertical alone; a shop with no record is not a cafe. */
  private boolean isCafe(String shopId) {
    Query byId = Query.query(Criteria.where("_id").is(shopId));
    byId.fields().include("verticalId");
    Shop shop = mongoTemplate.findOne(byId, Shop.class);
    return shop != null && ShopRateRulesPortImpl.CAFE_VERTICAL.equalsIgnoreCase(shop.getVerticalId());
  }

  /** Sums one collection's lot takes ({@code lots[]}) per lot, block and week of {@code dateField}. */
  private void addLotUse(Class<?> collection, String dateField, Object unitsOfTake, String shopId,
      List<Instant> blockStarts, Instant now, Map<String, long[]> units, Map<String, long[]> weekly,
      Map<String, Instant> last) {
    String field = dateField.substring(1);
    List<Document> pipeline =
        List.of(
            new Document("$match", new Document("shopId", shopId)
                .append(field, new Document("$gte", Date.from(blockStarts.get(blockStarts.size() - 1))))),
            new Document("$project", new Document("_id", 0).append(field, 1).append("lots", 1)),
            new Document("$unwind", "$lots"),
            new Document("$group", new Document("_id", new Document("lot", "$lots.lotId")
                .append("block", bucketIndex(dateField, blockStarts)).append("week", weekIndex(dateField, now)))
                .append("units", new Document("$sum", unitsOfTake))
                .append("last", new Document("$max", dateField))));
    for (Document row :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(collection))
            .aggregate(pipeline)
            .batchSize(RESULT_BATCH)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      Document k = row.get("_id", Document.class);
      String lotId = text(k.get("lot"));
      int block = k.get("block") instanceof Number n ? n.intValue() : -1;
      if (lotId == null || block < 0 || block >= blockStarts.size()) {
        continue;
      }
      long used = whole(row.get("units"));
      units.computeIfAbsent(lotId, id -> new long[blockStarts.size()])[block] += used;
      int week = k.get("week") instanceof Number n ? n.intValue() : -1;
      if (week >= 0 && week < PurchaseSuggestionMath.WEEKS) {
        weekly.computeIfAbsent(lotId, id -> new long[PurchaseSuggestionMath.WEEKS])[week] += used;
      }
      Instant at = instant(row.get("last"));
      if (at != null) {
        last.merge(lotId, at, (a, b) -> a.isAfter(b) ? a : b);
      }
    }
  }

  /**
   * The shop's lots the page needs, in one read: those that still hold stock, and those among
   * {@code soldLotIds} that have none left (their sales still count for their product).
   */
  public List<LotRow> lots(String shopId, Collection<String> soldLotIds) {
    Document positive = new Document("$gt", 0);
    List<Document> either = new ArrayList<>();
    either.add(new Document("currentBaseCount", positive));
    either.add(new Document("currentCount", positive));
    List<ObjectId> soldIds = new ArrayList<>();
    for (String id : soldLotIds) {
      if (ObjectId.isValid(id)) {
        soldIds.add(new ObjectId(id));
      }
    }
    if (!soldIds.isEmpty()) {
      either.add(new Document("_id", new Document("$in", soldIds)));
    }
    return lots(new Document("shopId", shopId).append("$or", either));
  }

  /** Products by id, keyed by id. */
  public Map<String, Product> products(Collection<String> ids) {
    Map<String, Product> out = new HashMap<>();
    if (!ids.isEmpty()) {
      for (Product product : productRepository.findByIdIn(ids)) {
        out.put(product.getId(), product);
      }
    }
    return out;
  }

  private List<LotRow> lots(Document filter) {
    Document fields =
        new Document("productId", 1)
            .append("currentBaseCount", 1)
            .append("currentCount", 1)
            .append("expiryDate", 1)
            .append("createdAt", 1)
            .append("vendorId", 1)
            .append("pricingId", 1)
            .append("batchNo", 1);
    List<LotRow> out = new ArrayList<>();
    for (Document d :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(Inventory.class))
            .find(filter)
            .projection(fields)
            .batchSize(RESULT_BATCH)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      out.add(
          new LotRow(
              String.valueOf(d.get("_id")),
              text(d.get("productId")),
              d.get("currentBaseCount") instanceof Number n ? n.intValue() : null,
              decimal(d.get("currentCount")),
              instant(d.get("expiryDate")),
              instant(d.get("createdAt")),
              text(d.get("vendorId")),
              text(d.get("pricingId")),
              text(d.get("batchNo"))));
    }
    return out;
  }

  /**
   * {@code 0} for the newest block, counting up, by the date {@code field} gives (e.g. {@code
   * "$soldAt"}); the last block takes everything older. Block {@code i} is {@code [starts[i],
   * starts[i-1])}.
   */
  public static Document bucketIndex(Object field, List<Instant> blockStarts) {
    List<Document> branches = new ArrayList<>();
    for (int i = 0; i < blockStarts.size() - 1; i++) {
      branches.add(
          new Document("case", new Document("$gte", List.of(field, Date.from(blockStarts.get(i)))))
              .append("then", i));
    }
    return new Document("$switch", new Document("branches", branches).append("default", blockStarts.size() - 1));
  }

  private static final long WEEK_MS = PurchaseSuggestionMath.WEEK_DAYS * 86_400_000L;

  /** Whole weeks between a bill's {@code soldAt} and {@code now}, from 0 up to the last week. */
  private static Document weekIndex(String field, Instant now) {
    Document weeksAgo =
        new Document(
            "$floor",
            new Document(
                "$divide", List.of(new Document("$subtract", List.of(Date.from(now), field)), WEEK_MS)));
    return new Document(
        "$max", List.of(0, new Document("$min", List.of(PurchaseSuggestionMath.WEEKS - 1, weeksAgo))));
  }

  /** The week a sale falls in, newest first, by the same rule as {@link #weekIndex}; -1 without a date. */
  static int weekOf(Instant soldAt, Instant now) {
    if (soldAt == null) {
      return -1;
    }
    long weeksAgo = Math.floorDiv(now.toEpochMilli() - soldAt.toEpochMilli(), WEEK_MS);
    return (int) Math.max(0, Math.min(PurchaseSuggestionMath.WEEKS - 1, weeksAgo));
  }

  /** The block a sale falls in, newest first; -1 when it is older than the window or has no date. */
  static int blockOf(Instant soldAt, List<Instant> blockStarts) {
    if (soldAt == null) {
      return -1;
    }
    for (int i = 0; i < blockStarts.size(); i++) {
      if (!soldAt.isBefore(blockStarts.get(i))) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Base units of {@code quantity} returned units of a sale line: the line's base quantity per unit
   * sold (4 dp, half-up) times the quantity, half-up; the quantity itself when the line has no
   * usable figures. The same rule {@code RefundService} uses to put the stock back.
   */
  static long refundedBaseQuantity(Document line, int quantity) {
    if (line == null) {
      return quantity;
    }
    int soldBase = line.get("baseQuantity") instanceof Number n ? n.intValue() : 0;
    BigDecimal sold = decimal(line.get("quantity"));
    if (sold == null || sold.signum() <= 0 || soldBase <= 0) {
      return quantity;
    }
    return BigDecimal.valueOf(soldBase)
        .divide(sold, 4, RoundingMode.HALF_UP)
        .multiply(BigDecimal.valueOf(quantity))
        .setScale(0, RoundingMode.HALF_UP)
        .longValue();
  }

  /** The stock lot of a grouped sale line, by the same rule the stored line uses. */
  static String lotOf(Document k) {
    PurchaseItem item = new PurchaseItem();
    item.setStockRef(k.getString("stockRef"));
    item.setSellableRef(k.getString("sellableRef"));
    item.setSellMode(k.getString("sellMode"));
    item.setMongoInventoryId(k.getString("inventoryId"));
    item.setMongoMenuItemId(k.getString("menuItemId"));
    String lotId = PurchaseItemRefs.stockLotId(item);
    return StringUtils.hasText(lotId) ? lotId : null;
  }

  /**
   * Base units of one sale line, worked out by MongoDB: its base quantity; without one, quantity ×
   * unit factor (1 when missing or not positive) rounded half-up; never below zero. Half-up is
   * {@code floor(x + 0.5)} because {@code $round} rounds halves to even.
   */
  static final Document BASE_UNITS_OF_LINE =
      new Document(
          "$max",
          List.of(
              0,
              new Document(
                  "$cond",
                  List.of(
                      new Document("$isNumber", "$items.baseQuantity"),
                      "$items.baseQuantity",
                      new Document(
                          "$floor",
                          new Document(
                              "$add",
                              List.of(
                                  new Document(
                                      "$multiply",
                                      List.of(
                                          new Document(
                                              "$cond",
                                              List.of(
                                                  new Document("$isNumber", "$items.quantity"), "$items.quantity", 0)),
                                          new Document(
                                              "$cond",
                                              List.of(
                                                  new Document("$gt", List.of("$items.unitFactor", 0)),
                                                  "$items.unitFactor",
                                                  1)))),
                                  0.5)))))));

  /** A summed quantity as a whole number, whatever numeric type MongoDB returned it in. */
  private static long whole(Object v) {
    BigDecimal value = decimal(v);
    return value == null ? 0 : Math.max(0, value.setScale(0, RoundingMode.HALF_UP).longValue());
  }

  private static BigDecimal decimal(Object v) {
    if (v == null) {
      return null;
    }
    if (v instanceof Decimal128 d) {
      return d.bigDecimalValue();
    }
    if (v instanceof BigDecimal b) {
      return b;
    }
    try {
      return new BigDecimal(v.toString());
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static String text(Object v) {
    return v instanceof String s && StringUtils.hasText(s) ? s : null;
  }

  private static Instant instant(Object v) {
    return v instanceof Date d ? d.toInstant() : null;
  }
}
