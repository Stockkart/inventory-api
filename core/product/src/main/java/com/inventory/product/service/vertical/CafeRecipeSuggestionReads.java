package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.CafeRecipeSuggestionMark;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.CafeWaste;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.InventoryCorrection;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.VendorPurchaseReturn;
import com.inventory.product.domain.model.enums.InventoryCorrectionLineStatus;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.service.PurchaseSuggestionQueries;
import com.inventory.product.service.PurchaseSuggestionQueries.LotSales;
import com.inventory.product.service.PurchaseSuggestionQueries.Refunded;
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
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * Every MongoDB read of the recipe suggestions, a fixed number per request whatever the number of
 * ingredients or counts. Time is cut into buckets at the count times ({@link
 * PurchaseSuggestionQueries#bucketIndex}, newest first: bucket {@code i} is {@code [starts[i],
 * starts[i-1])}, bucket 0 everything after the newest count), and each source is summed once inside
 * MongoDB per (ingredient, lot or sold ref) and bucket.
 */
@Component
public class CafeRecipeSuggestionReads {

  static final long MAX_TIME_MS = 15_000;
  private static final int BATCH = 5000;

  private final MongoTemplate mongo;
  private final PurchaseSuggestionQueries restock;

  public CafeRecipeSuggestionReads(MongoTemplate mongo, PurchaseSuggestionQueries restock) {
    this.mongo = mongo;
    this.restock = restock;
  }

  /**
   * Figures per bucket. Maps are keyed by ingredient (product) id, except {@code plates} and
   * {@code firstSale}, keyed by the sold line's {@code sellableRef}.
   *
   * @param unknownUse consumption records with a portion or extra sold without a recipe, plus menu
   *     lines on bills not yet deducted: what those plates used is unknown
   */
  record Figures(
      Map<String, long[]> expected,
      long[] unknownUse,
      Map<String, long[]> plates,
      Map<String, Instant[]> firstSale,
      Map<String, long[]> received,
      Map<String, long[]> thrownAway,
      Map<String, long[]> directSales,
      Map<String, long[]> vendorReturns,
      Map<String, long[]> corrections) {}

  /** The shop's counts since {@code since}, oldest first. */
  List<CafeStockCount> counts(String shopId, Instant since) {
    return mongo.find(
        Query.query(Criteria.where("shopId").is(shopId).and("countedAt").gte(since))
            .with(Sort.by(Sort.Direction.ASC, "countedAt")),
        CafeStockCount.class);
  }

  /** One of the shop's counts; null when it is not the shop's. */
  CafeStockCount count(String shopId, String countId) {
    return mongo.findOne(Query.query(Criteria.where("_id").is(countId).and("shopId").is(shopId)), CafeStockCount.class);
  }

  /** When the shop saved its first recipe; null when it never did. */
  Instant firstRecipeAt(String shopId) {
    CafeRecipeCutoff cutoff = mongo.findById(shopId, CafeRecipeCutoff.class);
    return cutoff == null ? null : cutoff.getFirstRecipeAt();
  }

  List<CafeRecipe> recipes(String shopId) {
    return mongo.find(Query.query(Criteria.where("shopId").is(shopId)), CafeRecipe.class);
  }

  CafeRecipe recipe(String shopId, String target) {
    return mongo.findById(CafeRecipe.idOf(shopId, target), CafeRecipe.class);
  }

  Map<String, Product> products(String shopId, Collection<String> ids) {
    Map<String, Product> out = new HashMap<>();
    mongo.find(Query.query(Criteria.where("shopId").is(shopId).and("_id").in(new ArrayList<>(ids))), Product.class)
        .forEach(p -> out.put(p.getId(), p));
    return out;
  }

  /** Lot id → product id for every lot of these products, empty ones included. */
  Map<String, String> lotsOf(String shopId, Collection<String> productIds) {
    Map<String, String> out = new HashMap<>();
    for (Document d : mongo.getCollection(mongo.getCollectionName(Inventory.class))
        .find(new Document("shopId", shopId).append("productId", new Document("$in", new ArrayList<>(productIds))))
        .projection(new Document("productId", 1))
        .batchSize(BATCH)
        .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      out.put(String.valueOf(d.get("_id")), d.getString("productId"));
    }
    return out;
  }

  List<CafeRecipeSuggestionMark> marks(String shopId, Collection<String> countIds) {
    return mongo.find(
        Query.query(Criteria.where("shopId").is(shopId).and("countId").in(new ArrayList<>(countIds))),
        CafeRecipeSuggestionMark.class);
  }

  CafeRecipeSuggestionMark mark(String id) {
    return mongo.findById(id, CafeRecipeSuggestionMark.class);
  }

  void saveMark(CafeRecipeSuggestionMark mark) {
    mongo.save(mark);
  }

  /** Every figure of the windows, bucketed at {@code starts} (count times, newest first). */
  Figures figures(String shopId, List<Instant> starts, Instant now, Map<String, String> lotToProduct,
      Collection<String> productIds) {
    int n = starts.size();
    Date from = Date.from(starts.get(n - 1));
    List<String> ids = new ArrayList<>(productIds);
    List<String> lots = new ArrayList<>(lotToProduct.keySet());

    // recipe expected per ingredient, and records with a portion or extra sold without a recipe
    Map<String, long[]> expected = new HashMap<>();
    long[] unknownUse = new long[n];
    Document consumption = first(aggregate(CafeRecipeConsumption.class, List.of(
        new Document("$match", new Document("shopId", shopId).append("soldAt", new Document("$gte", from))),
        new Document("$facet", new Document()
            .append("use", List.of(
                new Document("$unwind", "$lines"),
                new Document("$match", new Document("lines.productId", new Document("$in", ids))),
                group(new Document("p", "$lines.productId").append("b", bucket("$soldAt", starts)), "$lines.expected")))
            .append("missing", List.of(
                new Document("$match", new Document("missingTargets.0", new Document("$exists", true))),
                group(new Document("b", bucket("$soldAt", starts)), 1)))))));
    if (consumption != null) {
      consumption.getList("use", Document.class, List.of()).forEach(row -> add(expected, key(row, "p"), row, n));
      consumption.getList("missing", Document.class, List.of())
          .forEach(row -> addTo(unknownUse, row.get("_id", Document.class), row.get("total"), n));
    }

    // menu lines: plates and first sale per sold ref, and lines on bills not yet deducted
    Map<String, long[]> plates = new HashMap<>();
    Map<String, Instant[]> firstSale = new HashMap<>();
    for (Document row : aggregate(Purchase.class, List.of(
        new Document("$match", new Document("shopId", shopId).append("status", PurchaseStatus.COMPLETED.name())
            .append("soldAt", new Document("$gte", from)).append("items.sellMode", "menu")),
        new Document("$project", new Document("_id", 0).append("soldAt", 1).append("stockDeducted", 1)
            .append("items.sellMode", 1).append("items.sellableRef", 1).append("items.quantity", 1)),
        new Document("$unwind", "$items"),
        new Document("$match", new Document("items.sellMode", "menu")),
        new Document("$group", new Document("_id", new Document("ref", "$items.sellableRef")
                .append("b", bucket("$soldAt", starts)))
            .append("total", new Document("$sum", "$items.quantity"))
            .append("first", new Document("$min", "$soldAt"))
            .append("undeducted", new Document("$sum", new Document("$cond",
                List.of(new Document("$eq", List.of("$stockDeducted", true)), 0, 1)))))))) {
      Document k = row.get("_id", Document.class);
      int b = index(k, n);
      String ref = k.getString("ref");
      if (b < 0 || ref == null) {
        continue;
      }
      plates.computeIfAbsent(ref, r -> new long[n])[b] += whole(row.get("total"));
      if (row.get("first") instanceof Date d) {
        firstSale.computeIfAbsent(ref, r -> new Instant[n])[b] = d.toInstant();
      }
      unknownUse[b] += whole(row.get("undeducted"));
    }

    // lots received, by received date (else created)
    Map<String, long[]> received = new HashMap<>();
    Document receivedAt = new Document("$ifNull", List.of("$receivedDate", "$createdAt"));
    for (Document row : aggregate(Inventory.class, List.of(
        new Document("$match", new Document("shopId", shopId).append("productId", new Document("$in", ids))
            .append("$or", List.of(new Document("receivedDate", new Document("$gte", from)),
                new Document("receivedDate", null).append("createdAt", new Document("$gte", from))))),
        group(new Document("p", "$productId").append("b", bucket(receivedAt, starts)), "$receivedBaseCount")))) {
      add(received, key(row, "p"), row, n);
    }

    // thrown away as typed (what physically left)
    Map<String, long[]> thrownAway = new HashMap<>();
    for (Document row : aggregate(CafeWaste.class, List.of(
        new Document("$match", new Document("shopId", shopId).append("createdAt", new Document("$gte", from))
            .append("productId", new Document("$in", ids))),
        group(new Document("p", "$productId").append("b", bucket("$createdAt", starts)), "$quantity")))) {
      add(thrownAway, key(row, "p"), row, n);
    }

    // sold as itself, after customer returns (only returns with a lot go back into stock)
    Map<String, long[]> directSales = new HashMap<>();
    if (!lots.isEmpty()) {
      Map<String, LotSales> sold = restock.soldByLot(shopId, starts, now);
      Map<String, Refunded> refunded = restock.refundedByLot(shopId, starts, now);
      lotToProduct.forEach((lot, product) -> {
        LotSales s = sold.get(lot);
        Refunded r = refunded.get(lot);
        if (s == null && r == null) {
          return;
        }
        long[] into = directSales.computeIfAbsent(product, p -> new long[n]);
        for (int b = 0; b < n; b++) {
          into[b] += (s == null ? 0 : s.byBlock()[b]) - (r == null ? 0 : r.byBlock()[b]);
        }
      });
    }

    // goods sent back to the vendor, and approved stock corrections (requested - previous)
    Map<String, long[]> vendorReturns = new HashMap<>();
    Map<String, long[]> corrections = new HashMap<>();
    if (!lots.isEmpty()) {
      for (Document row : aggregate(VendorPurchaseReturn.class, List.of(
          new Document("$match", new Document("shopId", shopId).append("createdAt", new Document("$gte", from))
              .append("items.inventoryId", new Document("$in", lots))),
          new Document("$unwind", "$items"),
          new Document("$match", new Document("items.inventoryId", new Document("$in", lots))),
          group(new Document("lot", "$items.inventoryId").append("b", bucket("$createdAt", starts)),
              "$items.baseQuantityReturned")))) {
        add(vendorReturns, lotToProduct.get(key(row, "lot")), row, n);
      }
      Document approved = new Document("status", InventoryCorrectionLineStatus.APPROVED.name())
          .append("processedAt", new Document("$gte", from)).append("inventoryId", new Document("$in", lots));
      Document approvedLine = new Document();
      approved.forEach((k, v) -> approvedLine.append("lines." + k, v));
      for (Document row : aggregate(InventoryCorrection.class, List.of(
          new Document("$match", new Document("shopId", shopId).append("lines", new Document("$elemMatch", approved))),
          new Document("$unwind", "$lines"),
          new Document("$match", approvedLine),
          group(new Document("lot", "$lines.inventoryId").append("b", bucket("$lines.processedAt", starts)),
              new Document("$subtract", List.of(
                  new Document("$ifNull", List.of("$lines.requestedCurrentBaseCount", 0)),
                  new Document("$ifNull", List.of("$lines.previousCurrentBaseCount", 0)))))))) {
        add(corrections, lotToProduct.get(key(row, "lot")), row, n);
      }
    }
    return new Figures(expected, unknownUse, plates, firstSale, received, thrownAway, directSales, vendorReturns,
        corrections);
  }

  private Iterable<Document> aggregate(Class<?> collection, List<Document> pipeline) {
    return mongo.getCollection(mongo.getCollectionName(collection))
        .aggregate(pipeline)
        .batchSize(BATCH)
        .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS);
  }

  private static Document first(Iterable<Document> rows) {
    for (Document d : rows) {
      return d;
    }
    return null;
  }

  private static Document bucket(Object field, List<Instant> starts) {
    return PurchaseSuggestionQueries.bucketIndex(field, starts);
  }

  private static Document group(Document id, Object summed) {
    return new Document("$group", new Document("_id", id).append("total", new Document("$sum", summed)));
  }

  private static String key(Document row, String field) {
    Object v = row.get("_id", Document.class).get(field);
    return v == null ? null : String.valueOf(v);
  }

  private static int index(Document k, int n) {
    int b = k.get("b") instanceof Number num ? num.intValue() : -1;
    return b >= 0 && b < n ? b : -1;
  }

  private static void add(Map<String, long[]> into, String id, Document row, int n) {
    if (id != null) {
      addTo(into.computeIfAbsent(id, k -> new long[n]), row.get("_id", Document.class), row.get("total"), n);
    }
  }

  private static void addTo(long[] into, Document k, Object total, int n) {
    int b = index(k, n);
    if (b >= 0) {
      into[b] += whole(total);
    }
  }

  /** A summed figure as a whole number (signed), whatever numeric type MongoDB returned. */
  static long whole(Object v) {
    if (v instanceof Decimal128 d) {
      return d.bigDecimalValue().setScale(0, RoundingMode.HALF_UP).longValue();
    }
    if (v instanceof Number num) {
      return BigDecimal.valueOf(num.doubleValue()).setScale(0, RoundingMode.HALF_UP).longValue();
    }
    return 0;
  }
}
