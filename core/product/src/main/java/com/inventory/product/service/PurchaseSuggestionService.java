package com.inventory.product.service;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.VerticalFieldsReader;
import com.inventory.pricing.api.PricingLookup;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.PackagingUnitDefinition;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse.Counts;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse.Item;
import com.inventory.product.service.PurchaseSuggestionMath.LotStock;
import com.inventory.product.service.PurchaseSuggestionMath.Result;
import com.inventory.product.service.PurchaseSuggestionMath.Shelf;
import com.inventory.product.service.PurchaseSuggestionMath.Status;
import com.inventory.product.service.PurchaseSuggestionQueries.CountLoss;
import com.inventory.product.service.PurchaseSuggestionQueries.LotRow;
import com.inventory.product.service.PurchaseSuggestionQueries.LotSales;
import com.inventory.product.service.PurchaseSuggestionQueries.Refunded;
import com.inventory.product.service.PurchaseSuggestionQueries.Usage;
import com.inventory.product.service.vertical.InventoryVerticalExtensionHandler;
import com.inventory.user.api.VendorDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Builds the Restock page: for every product of the shop, how fast it sold over the last 90 days
 * against what is on the shelf, and how many to order for the period asked for.
 *
 * <p>A product is the row of the {@code product} collection; the sales and stock of all its lots
 * are added up through the lot's {@code productId}. A lot without a product is left out.
 *
 * <p>Cost to the database: seven reads at most, one after the other (see {@link
 * PurchaseSuggestionQueries} for the first four). The fifth is the expiry date and batch number of
 * the lots in stock, which a vertical (a pharmacy, a grocery) keeps in its own collection rather
 * than on the lot. The last two, what the listed products cost and who sells them, are by-id reads
 * for the rows actually sent. Each of the three is skipped when it has nothing to read, and no
 * read is made per product.
 */
@Service
public class PurchaseSuggestionService {

  /** Rows sent for the products to buy; the counts still cover every product. */
  static final int MAX_TO_BUY_ROWS = 500;

  /** Lots listed under one product. */
  static final int MAX_LOTS_PER_ROW = 10;

  /** Rows sent for products too new to judge. */
  static final int MAX_TOO_NEW_ROWS = 100;

  private static final double SECONDS_PER_DAY = 86_400.0;

  /**
   * Stock counts are read back this far, so the previous count of a count early in the look-back
   * is found. shortcut: an earlier count older than this falls back to the first receipt; read
   * further back if shops count that rarely.
   */
  static final int COUNT_LOOKBACK_DAYS = 2 * PurchaseSuggestionMath.LOOKBACK_DAYS;

  private final PurchaseSuggestionQueries queries;
  private final PricingLookup pricingLookup;
  private final VendorDirectory vendorDirectory;
  private final InventoryVerticalExtensionHandler extensionHandler;

  public PurchaseSuggestionService(
      PurchaseSuggestionQueries queries,
      PricingLookup pricingLookup,
      VendorDirectory vendorDirectory,
      InventoryVerticalExtensionHandler extensionHandler) {
    this.queries = queries;
    this.pricingLookup = pricingLookup;
    this.vendorDirectory = vendorDirectory;
    this.extensionHandler = extensionHandler;
  }

  public PurchaseSuggestionsResponse suggestions(String shopId, Integer coverDays) {
    return suggestions(shopId, coverDays, Instant.now());
  }

  /** Sales and lots of one product, added up over its lots. */
  private static final class Tally {
    final long[] sold = new long[PurchaseSuggestionMath.BLOCK_WEIGHTS.length];
    final long[] weekly = new long[PurchaseSuggestionMath.WEEKS];
    final List<LotRow> lots = new ArrayList<>();
    /** Stock count lines of this product, oldest first. */
    final List<CountLoss> counts = new ArrayList<>();

    long totalSold() {
      long total = 0;
      for (long units : sold) {
        total += units;
      }
      return total;
    }
  }

  /** A product that made the list, before its cost and vendor are read. */
  private record Row(
      Product product,
      Integer packSize,
      long[] sold,
      long[] weekly,
      long stock,
      Result result,
      Integer trendPercent,
      LotRow latestLot,
      List<PurchaseSuggestionsResponse.Lot> stockLots) {

    Status status() {
      return result.status();
    }

    String name() {
      return product.getName();
    }

    String vendorId() {
      return latestLot == null ? null : latestLot.vendorId();
    }

    String pricingId() {
      return latestLot == null ? null : latestLot.pricingId();
    }
  }

  PurchaseSuggestionsResponse suggestions(String shopId, Integer coverDays, Instant now) {
    int cover = coverDays == null ? PurchaseSuggestionMath.DEFAULT_COVER_DAYS : coverDays;
    if (cover < PurchaseSuggestionMath.MIN_COVER_DAYS || cover > PurchaseSuggestionMath.MAX_COVER_DAYS) {
      throw new ValidationException(
          "days must be between "
              + PurchaseSuggestionMath.MIN_COVER_DAYS
              + " and "
              + PurchaseSuggestionMath.MAX_COVER_DAYS);
    }

    List<Instant> blockStarts = new ArrayList<>();
    for (int i = 1; i <= PurchaseSuggestionMath.BLOCK_WEIGHTS.length; i++) {
      blockStarts.add(now.minus(Duration.ofDays((long) i * PurchaseSuggestionMath.BLOCK_DAYS)));
    }
    Map<String, LotSales> salesByLot = new HashMap<>(queries.soldByLot(shopId, blockStarts, now));
    // Ingredients are used, not sold: recipe use and throw-aways count like sales of their lot.
    Usage usage = queries.usage(shopId, blockStarts, now, now.minus(Duration.ofDays(COUNT_LOOKBACK_DAYS)));
    usage.byLot().forEach((lotId, used) -> salesByLot.merge(lotId, used, PurchaseSuggestionService::plus));
    Instant windowStart = blockStarts.get(blockStarts.size() - 1);
    boolean countLossInWindow = usage.counts().stream()
        .anyMatch(c -> c.loss() != 0 && !c.countedAt().isBefore(windowStart));
    // Nothing sold or used means nothing to plan for: no product can need restocking.
    if (salesByLot.isEmpty() && !countLossInWindow) {
      return response(cover, List.of(), List.of(), Map.of(), Map.of());
    }
    Map<String, Refunded> refundedByLot = queries.refundedByLot(shopId, blockStarts, now);
    Set<String> lotIds = new HashSet<>(salesByLot.keySet());
    usage.counts().forEach(c -> lotIds.addAll(c.lotIds()));
    List<LotRow> lots = queries.lots(shopId, lotIds);

    Map<String, Tally> byProduct = new HashMap<>();
    for (LotRow lot : lots) {
      if (lot.productId() == null) {
        continue;
      }
      Tally tally = byProduct.computeIfAbsent(lot.productId(), id -> new Tally());
      tally.lots.add(lot);
      LotSales sales = salesByLot.get(lot.id());
      if (sales != null) {
        Refunded refunded = refundedByLot.get(lot.id());
        // Net of what customers brought back; never below zero for one lot.
        for (int i = 0; i < tally.sold.length; i++) {
          tally.sold[i] += Math.max(0, sales.byBlock()[i] - (refunded == null ? 0 : refunded.byBlock()[i]));
        }
        for (int i = 0; i < tally.weekly.length; i++) {
          tally.weekly[i] += Math.max(0, sales.byWeek()[i] - (refunded == null ? 0 : refunded.byWeek()[i]));
        }
      }
    }

    for (CountLoss count : usage.counts()) {
      byProduct.computeIfAbsent(count.productId(), id -> new Tally()).counts.add(count);
    }

    // Only products that sold or were used can need buying, so only their records are read.
    Set<String> sellingProducts = new LinkedHashSet<>();
    byProduct.forEach(
        (productId, tally) -> {
          if (tally.totalSold() > 0
              || tally.counts.stream().anyMatch(c -> c.loss() != 0 && !c.countedAt().isBefore(windowStart))) {
            sellingProducts.add(productId);
          }
        });
    Map<String, Product> products = queries.products(sellingProducts);
    withVerticalFields(shopId, byProduct, sellingProducts);

    List<Row> toBuy = new ArrayList<>();
    List<Row> tooNew = new ArrayList<>();
    for (String productId : sellingProducts) {
      Product product = products.get(productId);
      if (product == null) {
        continue;
      }
      Row row = row(product, byProduct.get(productId), salesByLot, cover, now);
      if (row.status() == Status.TOO_NEW) {
        tooNew.add(row);
      } else if (row.status() != Status.OK) {
        toBuy.add(row);
      }
    }

    // Out of stock first (the fastest sellers on top), then whatever runs out soonest.
    toBuy.sort(
        Comparator.comparing((Row r) -> r.status() != Status.OUT_OF_STOCK)
            .thenComparing(r -> r.status() == Status.OUT_OF_STOCK ? 0 : r.result().daysLeft())
            .thenComparing(Comparator.comparingDouble((Row r) -> r.result().dailySale()).reversed())
            .thenComparing(Row::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
            .thenComparing(r -> r.product().getId()));
    tooNew.sort(
        Comparator.comparingDouble((Row r) -> r.result().dailySale())
            .reversed()
            .thenComparing(Row::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
            .thenComparing(r -> r.product().getId()));

    // Cost and vendor only for the rows that are sent.
    List<Row> sent = new ArrayList<>(toBuy.subList(0, Math.min(MAX_TO_BUY_ROWS, toBuy.size())));
    sent.addAll(tooNew.subList(0, Math.min(MAX_TOO_NEW_ROWS, tooNew.size())));
    Set<String> pricingIds = new LinkedHashSet<>();
    Set<String> vendorIds = new LinkedHashSet<>();
    for (Row row : sent) {
      if (row.pricingId() != null) {
        pricingIds.add(row.pricingId());
      }
      if (row.vendorId() != null) {
        vendorIds.add(row.vendorId());
      }
    }
    Map<String, BigDecimal> costs = new HashMap<>();
    if (!pricingIds.isEmpty()) {
      for (PricingView pricing : pricingLookup.findAllById(pricingIds)) {
        BigDecimal cost = pricing.effectiveCostPrice() != null ? pricing.effectiveCostPrice() : pricing.costPrice();
        if (cost != null && cost.signum() > 0) {
          costs.put(pricing.id(), cost);
        }
      }
    }
    Map<String, String> vendorNames = vendorIds.isEmpty() ? Map.of() : vendorDirectory.namesOf(vendorIds);
    return response(cover, toBuy, tooNew, costs, vendorNames);
  }

  /**
   * Fills in the expiry date and batch number a vertical keeps outside the lot. A pharmacy's lots
   * carry neither: the medical schema stores both in its extension collection, and without this
   * read every lot would look as if it never expired. Only lots that hold stock, of products that
   * sold, are asked for, in one read.
   */
  private void withVerticalFields(String shopId, Map<String, Tally> byProduct, Set<String> sellingProducts) {
    List<String> lotIds = new ArrayList<>();
    for (String productId : sellingProducts) {
      for (LotRow lot : byProduct.get(productId).lots) {
        if (holdsStock(lot)) {
          lotIds.add(lot.id());
        }
      }
    }
    if (lotIds.isEmpty()) {
      return;
    }
    Map<String, Map<String, Object>> fields = extensionHandler.loadExtensionFieldsBatch(shopId, lotIds);
    if (fields == null || fields.isEmpty()) {
      return;
    }
    for (String productId : sellingProducts) {
      List<LotRow> lots = byProduct.get(productId).lots;
      for (int i = 0; i < lots.size(); i++) {
        LotRow lot = lots.get(i);
        Map<String, Object> own = fields.get(lot.id());
        if (own == null) {
          continue;
        }
        Instant expiry = VerticalFieldsReader.expiryDateFrom(own);
        String batchNo = VerticalFieldsReader.batchNoFrom(own);
        lots.set(
            i,
            new LotRow(
                lot.id(),
                lot.productId(),
                lot.baseCount(),
                lot.legacyCount(),
                expiry != null ? expiry : lot.expiryDate(),
                lot.createdAt(),
                lot.vendorId(),
                lot.pricingId(),
                batchNo != null && !batchNo.isBlank() ? batchNo.trim() : lot.batchNo()));
      }
    }
  }

  private static boolean holdsStock(LotRow lot) {
    return lot.baseCount() != null ? lot.baseCount() > 0 : lot.legacyCount() != null && lot.legacyCount().signum() > 0;
  }

  private static PurchaseSuggestionsResponse response(
      int cover, List<Row> toBuy, List<Row> tooNew, Map<String, BigDecimal> costs, Map<String, String> vendorNames) {
    int outOfStock = 0;
    for (Row row : toBuy) {
      if (row.status() == Status.OUT_OF_STOCK) {
        outOfStock++;
      }
    }
    List<Item> items = new ArrayList<>();
    for (Row row : toBuy.subList(0, Math.min(MAX_TO_BUY_ROWS, toBuy.size()))) {
      items.add(item(row, costs, vendorNames));
    }
    for (Row row : tooNew.subList(0, Math.min(MAX_TOO_NEW_ROWS, tooNew.size()))) {
      items.add(item(row, costs, vendorNames));
    }
    return new PurchaseSuggestionsResponse(
        cover,
        PurchaseSuggestionMath.safetyDays(cover),
        PurchaseSuggestionMath.LOOKBACK_DAYS,
        new Counts(toBuy.size(), outOfStock, tooNew.size()),
        items);
  }

  /** One product's numbers from its lots: stock, the days it was on the shelf, and the suggestion. */
  private static Row row(Product product, Tally tally, Map<String, LotSales> salesByLot, int cover, Instant now) {
    Integer packSize = packSize(product);
    long stock = 0;
    List<LotStock> stockLots = new ArrayList<>();
    List<PurchaseSuggestionsResponse.Lot> shownLots = new ArrayList<>();
    List<Shelf> shelves = new ArrayList<>();
    Instant firstSeen = product.getCreatedAt();
    LotRow latest = null;
    for (LotRow lot : tally.lots) {
      if (lot.createdAt() != null && (firstSeen == null || lot.createdAt().isBefore(firstSeen))) {
        firstSeen = lot.createdAt();
      }
      if (latest == null || isNewer(lot, latest)) {
        latest = lot;
      }
      double arrivedDaysAgo =
          lot.createdAt() == null ? PurchaseSuggestionMath.LOOKBACK_DAYS : daysBetween(lot.createdAt(), now);
      long quantity = baseCount(lot, packSize);
      if (quantity > 0) {
        stock += quantity;
        Double daysToExpiry = lot.expiryDate() == null ? null : daysBetween(now, lot.expiryDate());
        stockLots.add(new LotStock(quantity, daysToExpiry));
        shownLots.add(new PurchaseSuggestionsResponse.Lot(lot.batchNo(), quantity, lot.expiryDate(), lot.createdAt()));
        // On the shelf until now, or until it expired.
        shelves.add(new Shelf(arrivedDaysAgo, daysToExpiry != null && daysToExpiry < 0 ? -daysToExpiry : 0));
      } else {
        // Sold out: it left the shelf on the day of its last sale.
        LotSales sales = salesByLot.get(lot.id());
        if (sales != null && sales.lastSoldAt() != null) {
          shelves.add(new Shelf(arrivedDaysAgo, daysBetween(sales.lastSoldAt(), now)));
        }
      }
    }
    double ageDays = firstSeen == null ? PurchaseSuggestionMath.LOOKBACK_DAYS : daysBetween(firstSeen, now);
    addCountLosses(tally, ageDays, now);
    double[] available = PurchaseSuggestionMath.availableDaysByBlock(shelves);
    Result result = PurchaseSuggestionMath.suggest(tally.sold, available, ageDays, stockLots, cover);
    // Earliest expiry first, as they will be sold; lots that never expire last.
    shownLots.sort(
        Comparator.comparing(
                PurchaseSuggestionsResponse.Lot::expiryDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(
                PurchaseSuggestionsResponse.Lot::receivedAt, Comparator.nullsLast(Comparator.naturalOrder())));
    return new Row(
        product,
        packSize,
        tally.sold,
        tally.weekly,
        stock,
        result,
        PurchaseSuggestionMath.trendPercent(tally.sold, available),
        latest,
        List.copyOf(shownLots.subList(0, Math.min(MAX_LOTS_PER_ROW, shownLots.size()))));
  }

  /**
   * Adds each count's loss, spread evenly over the days since the previous count of the product
   * (or since it was first received), so a count never reads as one day's spike. Found extra lowers
   * use; no block or week goes below 0.
   */
  private static void addCountLosses(Tally tally, double ageDays, Instant now) {
    Instant previous = null;
    for (CountLoss count : tally.counts) {
      double toDaysAgo = daysBetween(count.countedAt(), now);
      double fromDaysAgo = previous == null ? Math.max(ageDays, toDaysAgo) : daysBetween(previous, now);
      previous = count.countedAt();
      if (count.loss() == 0 || toDaysAgo >= PurchaseSuggestionMath.LOOKBACK_DAYS) {
        continue;
      }
      long[] blocks = PurchaseSuggestionMath.spread(
          count.loss(), fromDaysAgo, toDaysAgo, PurchaseSuggestionMath.BLOCK_DAYS, tally.sold.length);
      long[] weeks = PurchaseSuggestionMath.spread(
          count.loss(), fromDaysAgo, toDaysAgo, PurchaseSuggestionMath.WEEK_DAYS, PurchaseSuggestionMath.WEEKS);
      for (int i = 0; i < blocks.length; i++) {
        tally.sold[i] += blocks[i];
      }
      for (int i = 0; i < weeks.length; i++) {
        tally.weekly[i] += weeks[i];
      }
    }
    for (int i = 0; i < tally.sold.length; i++) {
      tally.sold[i] = Math.max(0, tally.sold[i]);
    }
    for (int i = 0; i < tally.weekly.length; i++) {
      tally.weekly[i] = Math.max(0, tally.weekly[i]);
    }
  }

  /** Two lots' figures added up; the later last use wins. */
  private static LotSales plus(LotSales a, LotSales b) {
    long[] blocks = a.byBlock().clone();
    for (int i = 0; i < blocks.length && i < b.byBlock().length; i++) {
      blocks[i] += b.byBlock()[i];
    }
    long[] weeks = a.byWeek().clone();
    for (int i = 0; i < weeks.length && i < b.byWeek().length; i++) {
      weeks[i] += b.byWeek()[i];
    }
    Instant last = a.lastSoldAt() == null ? b.lastSoldAt()
        : b.lastSoldAt() == null || a.lastSoldAt().isAfter(b.lastSoldAt()) ? a.lastSoldAt() : b.lastSoldAt();
    return new LotSales(blocks, weeks, last);
  }

  /** The lot received later; a lot with no date is the older one. */
  private static boolean isNewer(LotRow lot, LotRow than) {
    if (lot.createdAt() == null) {
      return false;
    }
    return than.createdAt() == null || lot.createdAt().isAfter(than.createdAt());
  }

  private static Item item(Row row, Map<String, BigDecimal> costs, Map<String, String> vendorNames) {
    Product product = row.product();
    Result result = row.result();
    Integer packSize = row.packSize();
    long soldLast90 = 0;
    for (long units : row.sold()) {
      soldLast90 += units;
    }
    String packUnit = packSize == null ? null : product.getUnitConversions().getUnit();
    Long packs = PurchaseSuggestionMath.packs(result.suggestedQuantity(), packSize);

    // A lot's cost is for one pack when the product has packs, else for one base unit.
    BigDecimal unitCost = row.pricingId() == null ? null : costs.get(row.pricingId());
    Long orderUnits = packs != null ? packs : result.suggestedQuantity();
    BigDecimal estimatedCost =
        unitCost == null || orderUnits == null
            ? null
            : unitCost.multiply(BigDecimal.valueOf(orderUnits)).setScale(2, RoundingMode.HALF_UP);

    // A vendor that no longer exists is no vendor: the row must not point at a name nobody can read.
    String vendorName = row.vendorId() == null ? null : vendorNames.get(row.vendorId());
    // The chart reads left to right, so the oldest week comes first.
    List<Long> weeklySales = new ArrayList<>();
    for (int week = row.weekly().length - 1; week >= 0; week--) {
      weeklySales.add(row.weekly()[week]);
    }
    return new Item(
        product.getId(),
        product.getName(),
        product.getCompanyName(),
        product.getBarcode(),
        product.getBaseUnit(),
        unitLabel(product.getBaseUnit()),
        packUnit,
        unitLabel(packUnit),
        packSize,
        result.status().name(),
        row.sold()[0],
        soldLast90,
        BigDecimal.valueOf(result.dailySale()).setScale(2, RoundingMode.HALF_UP).doubleValue(),
        row.stock(),
        result.usableStock(),
        result.daysLeft(),
        result.outOfStockDays(),
        result.suggestedQuantity(),
        packs,
        vendorName == null ? null : row.vendorId(),
        vendorName,
        unitCost == null ? null : unitCost.setScale(2, RoundingMode.HALF_UP),
        estimatedCost,
        row.trendPercent(),
        weeklySales,
        row.stockLots());
  }

  /** A unit code's name from the packaging catalog (TBS → TABLETS); the code itself when unknown. */
  private static String unitLabel(String unit) {
    if (unit == null || unit.isBlank()) {
      return null;
    }
    return PackagingUnitCatalog.find(unit).map(PackagingUnitDefinition::getLabel).orElse(unit.trim());
  }

  /** Base units in one pack; null when the product is not sold or bought in packs. */
  private static Integer packSize(Product product) {
    if (product.getUnitConversions() == null) {
      return null;
    }
    Integer factor = product.getUnitConversions().getFactor();
    return factor != null && factor > 1 ? factor : null;
  }

  /** A lot's base units: its base count, else its legacy count × pack size rounded half-up. */
  private static long baseCount(LotRow lot, Integer packSize) {
    if (lot.baseCount() != null) {
      return lot.baseCount();
    }
    if (lot.legacyCount() == null) {
      return 0;
    }
    int factor = packSize == null ? 1 : packSize;
    return lot.legacyCount().multiply(BigDecimal.valueOf(factor)).setScale(0, RoundingMode.HALF_UP).longValue();
  }

  private static double daysBetween(Instant from, Instant to) {
    return Duration.between(from, to).getSeconds() / SECONDS_PER_DAY;
  }
}
