package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.Inventory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.Meta;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface InventoryRepository extends MongoRepository<Inventory, String> {

  /** Lots by id, in one reply for up to 5,000 (the driver's default first batch is 101; the rest cost a getMore). */
  @Meta(cursorBatchSize = 5000)
  List<Inventory> findByIdIn(List<String> ids);

  /** Rows not yet linked to a catalog product (used by the one-off product backfill). */
  List<Inventory> findByShopIdAndProductIdIsNull(String shopId);

  List<Inventory> findByShopIdAndCurrentCountLessThanEqual(String shopId, Integer threshold);

  List<Inventory> findByShopId(String shopId, Pageable pageable);

  /** In-stock lots only; used when a selling screen asks to leave sold-out lots out. */
  List<Inventory> findByShopIdAndCurrentCountGreaterThan(
      String shopId, BigDecimal threshold, Pageable pageable);

  List<Inventory> findByShopId(String shopId);

  /**
   * Find all inventories by lotId.
   *
   * @param lotId the lot ID
   * @return list of inventories with the given lotId
   */
  List<Inventory> findByLotId(String lotId);

  long countByShopId(String shopId);

  /** True when any lot of the shop, sold out or not, points at this catalog product. */
  boolean existsByShopIdAndProductId(String shopId, String productId);

  long countByShopIdAndCurrentCountGreaterThan(String shopId, BigDecimal threshold);

  @Aggregation(pipeline = {
    "{ $match: { 'shopId': ?0, 'lotId': { $exists: true, $ne: null } } }",
    "{ $group: { _id: '$lotId' } }",
    "{ $count: 'total' }"
  })
  List<CountResult> countDistinctLotsByShopId(String shopId);

  public static class CountResult {
    private long total;
    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
  }

  /**
   * Find all inventories by shopId and lotId.
   *
   * @param shopId the shop ID
   * @param lotId the lot ID
   * @return list of inventories with the given shopId and lotId
   */
  List<Inventory> findByShopIdAndLotId(String shopId, String lotId);

  @Query("{ 'shopId': ?0, '$or': [ " +
      "{ 'barcode': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'name': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'companyName': { '$regex': ?1, '$options': 'i' } } " +
      "] }")
  List<Inventory> searchByShopIdAndQuery(String shopId, String query);

  List<Inventory> findByShopIdAndBarcode(String shopId, String barcode);

  /** Inventory rows for a shop whose catalog product matches a text search (identity on Product). */
  List<Inventory> findByShopIdAndProductIdIn(String shopId, java.util.Collection<String> productIds);

  /**
   * Lots of the given products with only {@code productId} loaded: which products have a lot.
   * Served from {@code shop_product_idx} alone ({@code _id} excluded), no lot document is read.
   */
  @Query(
      value = "{ 'shopId': ?0, 'productId': { $in: ?1 } }",
      fields = "{ 'productId': 1, '_id': 0 }")
  List<Inventory> findProductIdsByShopIdAndProductIdIn(
      String shopId, java.util.Collection<String> productIds);

  /**
   * Lots with stock, with only the fields the Barcodes page Existing list needs (served by
   * {@code shop_stock_idx}). The name contains "LotSummaries" so {@code InventoryProductReadAspect}
   * does not load every product to fill catalog fields this caller never reads.
   */
  @Query(
      value = "{ 'shopId': ?0, 'currentCount': { $gt: 0 } }",
      fields = "{ '_id': 1, 'productId': 1, 'currentBaseCount': 1, 'currentCount': 1 }")
  List<Inventory> findStockedLotSummariesByShopId(String shopId);

  /** Most recently registered lot for a catalog product (registration prefill). */
  Optional<Inventory> findFirstByShopIdAndProductIdOrderByCreatedAtDesc(
      String shopId, String productId);

  /**
   * Find inventories by shop and created-at date range (inclusive).
   * Used for GSTR-2 inward supply reporting (inventory received in period).
   */
  /**
   * Half-open period: the first instant counts, the last does not.
   *
   * <p>Spelt as a query rather than derived from the name, because a derived
   * method cannot put two conditions on one property -- Spring Data raises
   * {@code InvalidMongoDbApiUsageException} at the first call. Derived {@code
   * Between} would compile, but it is exclusive at both ends on MongoDB, and
   * these timestamps are dates far more often than times, so anything stamped
   * midnight on the 1st fell outside its own month.
   */
  @Query("{ 'shopId': ?0, 'createdAt': { '$gte': ?1, '$lt': ?2 } }")
  List<Inventory> findByShopIdAndCreatedAtInPeriod(
      String shopId, Instant startInclusive, Instant endExclusive);

  /**
   * Check if a lotId exists for a given shop.
   *
   * @param shopId the shop ID
   * @param lotId the lot ID
   * @return true if lotId exists for the shop
   */
  boolean existsByShopIdAndLotId(String shopId, String lotId);

  /**
   * Find distinct lotIds for a shop with aggregation.
   * Returns lot summaries with product count and timestamps.
   */
  @Aggregation(pipeline = {
      "{ $match: { 'shopId': ?0, 'lotId': { $exists: true, $ne: null } } }",
      "{ $group: { " +
          "_id: '$lotId', " +
          "productCount: { $sum: 1 }, " +
          "createdAt: { $min: '$createdAt' }, " +
          "lastUpdated: { $max: '$updatedAt' }, " +
          "firstProductName: { $first: '$name' } " +
      "} }",
      "{ $sort: { lastUpdated: -1 } }",
      "{ $project: { " +
          "lotId: '$_id', " +
          "productCount: 1, " +
          "createdAt: 1, " +
          "lastUpdated: 1, " +
          "firstProductName: 1, " +
          "_id: 0 " +
      "} }"
  })
  List<LotSummaryProjection> getLotSummariesByShopId(String shopId);

  /**
   * Find distinct lotIds for a shop matching search query.
   */
  @Aggregation(pipeline = {
      "{ $match: { " +
          "'shopId': ?0, " +
          "'lotId': { $exists: true, $ne: null, $regex: ?1, $options: 'i' } " +
      "} }",
      "{ $group: { " +
          "_id: '$lotId', " +
          "productCount: { $sum: 1 }, " +
          "createdAt: { $min: '$createdAt' }, " +
          "lastUpdated: { $max: '$updatedAt' }, " +
          "firstProductName: { $first: '$name' } " +
      "} }",
      "{ $sort: { lastUpdated: -1 } }",
      "{ $project: { " +
          "lotId: '$_id', " +
          "productCount: 1, " +
          "createdAt: 1, " +
          "lastUpdated: 1, " +
          "firstProductName: 1, " +
          "_id: 0 " +
      "} }"
  })
  List<LotSummaryProjection> searchLotSummariesByShopId(String shopId, String query);

  /**
   * Projection class for lot summary aggregation results.
   * Using a concrete class instead of interface to avoid Spring Data MongoDB projection issues.
   */
  public static class LotSummaryProjection {
    private String lotId;
    private Integer productCount;
    private Instant createdAt;
    private Instant lastUpdated;
    private String firstProductName;

    public LotSummaryProjection() {
    }

    public String getLotId() {
      return lotId;
    }

    public void setLotId(String lotId) {
      this.lotId = lotId;
    }

    public Integer getProductCount() {
      return productCount;
    }

    public void setProductCount(Integer productCount) {
      this.productCount = productCount;
    }

    public Instant getCreatedAt() {
      return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
      this.createdAt = createdAt;
    }

    public Instant getLastUpdated() {
      return lastUpdated;
    }

    public void setLastUpdated(Instant lastUpdated) {
      this.lastUpdated = lastUpdated;
    }

    public String getFirstProductName() {
      return firstProductName;
    }

    public void setFirstProductName(String firstProductName) {
      this.firstProductName = firstProductName;
    }
  }
}

