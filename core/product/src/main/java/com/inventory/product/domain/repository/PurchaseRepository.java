package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.EstimateState;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PurchaseRepository extends MongoRepository<Purchase, String> {

  Optional<Purchase> findByUserIdAndShopIdAndStatus(String userId, String shopId, PurchaseStatus status);

  List<Purchase> findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
      String userId, String shopId, PurchaseStatus status);

  List<Purchase> findByShopIdAndStatus(String shopId, PurchaseStatus status);

  /** True when the shop has a sale in this status; served by the {shopId, status, soldAt} index. */
  boolean existsByShopIdAndStatus(String shopId, PurchaseStatus status);

  List<Purchase> findByShopIdAndDocumentTypeOrderByUpdatedAtDesc(
      String shopId, DocumentType documentType);

  List<Purchase> findByShopIdAndDocumentTypeAndEstimateStateOrderByUpdatedAtDesc(
      String shopId, DocumentType documentType, EstimateState estimateState);

  Page<Purchase> findByShopIdAndDocumentTypeAndEstimateStateNot(
      String shopId, DocumentType documentType, EstimateState excludedState, Pageable pageable);

  Page<Purchase> findByShopIdAndDocumentTypeAndEstimateState(
      String shopId, DocumentType documentType, EstimateState estimateState, Pageable pageable);

  Optional<Purchase> findByIdAndUserIdAndShopId(String id, String userId, String shopId);

  Optional<Purchase> findByIdAndShopId(String id, String shopId);

  /**
   * The table bills that can hold a cafe table, in one read (cafe-dine-in-ux G1, G3): every open one
   * (CREATED, PENDING), and those completed since {@code dayStart} with a kitchen round not marked
   * served. A phone order's round is never marked on the bill (its order is delivered instead), so
   * those match too and {@code CafeTableOccupancy} decides.
   */
  @Query(
      "{ 'shopId': ?0, 'cafeTableGroupId': { $ne: null }, $or: ["
          + " { 'status': { $in: ['CREATED', 'PENDING'] } },"
          + " { 'status': 'COMPLETED', 'soldAt': { $gte: ?1 }, 'cafeKotPunches': { $elemMatch: { 'servedAt': null } } } ] }")
  List<Purchase> findCafeTableBillsHolding(String shopId, Instant dayStart);

  /** Open QR table bills of the shop: shop-owned, so every user lists them. */
  List<Purchase> findByShopIdAndStatusAndCafeTableGroupIdNotNull(String shopId, PurchaseStatus status);

  Optional<Purchase> findByUserIdAndShopIdAndStatusIn(String userId, String shopId, List<PurchaseStatus> statuses);

  Page<Purchase> findByShopId(String shopId, Pageable pageable);

  Page<Purchase> findByShopIdAndUserId(String shopId, String userId, Pageable pageable);

  /**
   * Find purchases by shop ID and invoice number.
   *
   * @param shopId the shop ID
   * @param invoiceNo the invoice number
   * @return list of purchases matching the criteria
   */
  List<Purchase> findByShopIdAndInvoiceNo(String shopId, String invoiceNo);

  /**
   * Find purchases by shop ID and customer ID.
   *
   * @param shopId the shop ID
   * @param customerId the customer ID
   * @return list of purchases matching the criteria
   */
  List<Purchase> findByShopIdAndCustomerId(String shopId, String customerId);

  /**
   * Find purchases by shop ID, invoice number, and customer ID.
   *
   * @param shopId the shop ID
   * @param invoiceNo the invoice number
   * @param customerId the customer ID
   * @return list of purchases matching the criteria
   */
  List<Purchase> findByShopIdAndInvoiceNoAndCustomerId(String shopId, String invoiceNo, String customerId);

  /**
   * Find purchases by shop ID and list of customer IDs with pagination.
   *
   * @param shopId the shop ID
   * @param customerIds list of customer IDs
   * @param pageable pagination information
   * @return page of purchases matching the criteria
   */
  Page<Purchase> findByShopIdAndCustomerIdIn(String shopId, List<String> customerIds, Pageable pageable);

  /**
   * Find purchases by shop ID and invoice number using regex pattern (case-insensitive).
   *
   * @param shopId the shop ID
   * @param invoiceNoPattern the invoice number regex pattern
   * @return list of purchases matching the criteria
   */
  @Query("{ 'shopId': ?0, 'invoiceNo': { '$regex': ?1, '$options': 'i' } }")
  List<Purchase> findByShopIdAndInvoiceNoRegex(String shopId, String invoiceNoPattern);

  /**
   * Find purchases by shop ID and sold-at date range (inclusive).
   * Used for GSTR-1 and other period-based reports.
   */
  @Query("{ 'shopId': ?0, 'soldAt': { '$gte': ?1, '$lt': ?2 } }")
  List<Purchase> findByShopIdAndSoldAtInPeriod(
      String shopId, Instant startInclusive, Instant endExclusive);

  /**
   * Find completed purchases by shop ID and sold-at date range (inclusive).
   * Used for GSTR-1 so only invoiced sales are included.
   */
  @Query("{ 'shopId': ?0, 'status': ?1, 'soldAt': { '$gte': ?2, '$lt': ?3 } }")
  List<Purchase> findByShopIdAndStatusAndSoldAtInPeriod(
      String shopId, PurchaseStatus status, Instant startInclusive, Instant endExclusive);

  /**
   * Completed purchases invoiced in a period: {@code soldAt} in range.
   *
   * <p>{@code updatedAt} counts only for a legacy sale that never got a {@code soldAt}. It used to
   * count for every sale, so a bill edited, paid or renumbered in a later month was filed again in
   * that month's GSTR-1 -- an invoice already reported, reported twice.
   */
  @Query("{ 'shopId': ?0, 'status': ?1, '$or': [ "
      + "{ 'soldAt': { '$gte': ?2, '$lt': ?3 } }, "
      + "{ 'soldAt': null, 'updatedAt': { '$gte': ?2, '$lt': ?3 } } "
      + "] }")
  List<Purchase> findCompletedPurchasesInPeriod(
      String shopId, PurchaseStatus status, Instant startInclusive, Instant endExclusive);

  /**
   * True if the shop has at least one completed REGULAR (or legacy null-mode) sale with an invoice
   * number.
   */
  @Query(
      value =
          "{ 'shopId': ?0, 'status': 'COMPLETED', 'invoiceNo': { '$exists': true, '$nin': [null, ''] },"
              + " '$or': [ { 'billingMode': 'REGULAR' }, { 'billingMode': null }, { 'billingMode': { '$exists': false } } ] }",
      exists = true)
  boolean existsCompletedRegularInvoice(String shopId);

  /**
   * A page of one customer's completed sales, sold from {@code soldFrom} up to but not including
   * {@code soldTo}. Plain matches, unlike {@link #search}, so the
   * {shopId, customerId, soldAt} index serves it.
   */
  @Query("{ 'shopId': ?0, 'customerId': ?1, 'status': 'COMPLETED', 'soldAt': { '$gte': ?2, '$lt': ?3 } }")
  Page<Purchase> findCustomerBills(
      String shopId, String customerId, Instant soldFrom, Instant soldTo, Pageable pageable);

  /**
   * A page of the shop's sales narrowed by any combination of invoice number,
   * date, customer and product.
   *
   * <p>Every criterion is optional, and a null one has to leave the query as
   * though it were not there. A plain clause cannot do that -- {@code $regex}
   * rejects a null outright, and {@code $in} rejects anything but an array, both
   * at parse time, so an {@code $or} guard beside them does not save it. Written
   * as an aggregation expression they are evaluated rather than matched, and a
   * null guard short-circuits before the operator is reached.
   *
   * <p>{@code $ifNull} covers the sales that have no invoice number -- an open
   * or cancelled cart -- which a regex could otherwise never match, and which
   * belong in an unfiltered list.
   *
   * @param invoiceNo matched as a case-insensitive substring; quote it if it may
   *     contain a regex character
   * @param soldFrom inclusive lower bound on {@code soldAt}
   * @param soldTo exclusive upper bound, so a caller passing the day after
   *     covers the whole of the last day
   * @param customerIds restricts to these customers when given
   * @param product restricts to sales with a line whose name it matches, as a
   *     case-insensitive regular expression; pass null, not an empty string, for
   *     no restriction. Evaluated in the same pass as the other criteria (the
   *     lines are in the sale's own document), so it adds no query.
   */
  @Query("{ 'shopId': ?0, $expr: { $and: ["
      + "  { $or: [ { $eq: [?1, null] }, { $regexMatch: {"
      + "      input: { $ifNull: ['$invoiceNo', ''] }, regex: ?1, options: 'i' } } ] },"
      + "  { $or: [ { $eq: [?2, null] }, { $gte: ['$soldAt', ?2] } ] },"
      + "  { $or: [ { $eq: [?3, null] }, { $lt:  ['$soldAt', ?3] } ] },"
      + "  { $or: [ { $eq: [?4, null] }, { $in:  ['$customerId', ?4] } ] },"
      + "  { $or: [ { $eq: [?5, null] }, { $anyElementTrue: { $map: {"
      + "      input: { $ifNull: ['$items', []] }, as: 'line',"
      + "      in: { $regexMatch: {"
      + "        input: { $ifNull: ['$$line.name', ''] }, regex: ?5, options: 'i' } } } } } ] }"
      + "] } }")
  Page<Purchase> search(
      String shopId,
      String invoiceNo,
      Instant soldFrom,
      Instant soldTo,
      Collection<String> customerIds,
      String product,
      Pageable pageable);
}

