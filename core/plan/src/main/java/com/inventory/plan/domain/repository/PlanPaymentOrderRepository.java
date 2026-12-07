package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PlanPaymentOrderRepository extends MongoRepository<PlanPaymentOrder, String> {

  Optional<PlanPaymentOrder> findByIdAndShopId(String id, String shopId);

  Optional<PlanPaymentOrder> findByProviderAndProviderOrderId(String provider, String providerOrderId);

  Optional<PlanPaymentOrder> findByProviderAndProviderPaymentId(String provider, String providerPaymentId);

  /**
   * First fulfilled order that bought a plan. {@code addOnOnly} is passed as true: "Not" matches
   * {@code $ne: true}, so orders saved before the field existed (no addOnOnly) still count.
   */
  Optional<PlanPaymentOrder> findFirstByShopIdAndStatusAndAddOnOnlyNotOrderByFulfilledAtAsc(String shopId,
      String status, boolean addOnOnly);

  List<PlanPaymentOrder> findByShopIdAndStatusIn(String shopId, Collection<String> statuses);

  List<PlanPaymentOrder> findByShopIdInAndStatusIn(Collection<String> shopIds, Collection<String> statuses);

  Optional<PlanPaymentOrder> findByShopIdAndIdempotencyKey(String shopId, String idempotencyKey);

  /** Only the fields the plan MIS reads (not idempotency, gateway or fulfilment fields). */
  String MIS_FIELDS = "{ 'shopId': 1, 'status': 1, 'amount': 1, 'discountTotal': 1, 'walletCredit': 1,"
      + " 'taxableAmount': 1, 'gstAmount': 1, 'gstRatePercent': 1, 'refundedAmount': 1, 'refundSource': 1,"
      + " 'items': 1, 'planCode': 1, 'planName': 1, 'paidAt': 1, 'refundedAt': 1 }";

  @Query(value = "{ 'status': { $in: ?0 }, 'paidAt': { $gte: ?1, $lt: ?2 } }", fields = MIS_FIELDS)
  List<PlanPaymentOrder> findByStatusInAndPaidAtGreaterThanEqualAndPaidAtLessThan(
      Collection<String> statuses, Instant from, Instant to);

  @Query(value = "{ 'refundedAt': { $gte: ?0, $lt: ?1 } }", fields = MIS_FIELDS)
  List<PlanPaymentOrder> findByRefundedAtGreaterThanEqualAndRefundedAtLessThan(Instant from, Instant to);

  /**
   * Admin audit reads: whole orders (the audit row shows gateway, receipt and failure fields), without
   * the idempotency fields. Kept apart from the MIS queries above, which stay projected.
   */
  String AUDIT_FIELDS = "{ 'idempotencyKey': 0, 'requestHash': 0 }";

  @Query(value = "{ 'createdAt': { $gte: ?0, $lt: ?1 } }", fields = AUDIT_FIELDS)
  List<PlanPaymentOrder> findAuditByCreatedAt(Instant from, Instant to);

  @Query(value = "{ 'paidAt': { $gte: ?0, $lt: ?1 } }", fields = AUDIT_FIELDS)
  List<PlanPaymentOrder> findAuditByPaidAt(Instant from, Instant to);

  @Query(value = "{ 'refundedAt': { $gte: ?0, $lt: ?1 } }", fields = AUDIT_FIELDS)
  List<PlanPaymentOrder> findAuditByRefundedAt(Instant from, Instant to);

  /** Every order of one shop, for the audit's whole-history view (a shop has a handful). */
  @Query(value = "{ 'shopId': ?0 }", fields = AUDIT_FIELDS)
  List<PlanPaymentOrder> findByShopId(String shopId);

  /**
   * Paid orders of these shops from before {@code before}; orders older than paidAt count by createdAt.
   * Each {@code $or} branch starts with shopId and status, so both are served by index
   * {@code shop_status_paidAt} (the legacy branch as {@code paidAt: null}, then createdAt on the few
   * legacy rows it finds).
   */
  @Query(value = "{ $or: [ { 'shopId': { $in: ?0 }, 'status': { $in: ?1 }, 'paidAt': { $lt: ?2 } },"
      + " { 'shopId': { $in: ?0 }, 'status': { $in: ?1 }, 'paidAt': null, 'createdAt': { $lt: ?2 } } ] }",
      fields = "{ 'shopId': 1 }")
  List<PlanPaymentOrder> findPaidBefore(Collection<String> shopIds, Collection<String> statuses, Instant before);
  /** The newest still-payable order for the same cart, for checkouts sent without Idempotency-Key. */
  Optional<PlanPaymentOrder> findFirstByShopIdAndRequestHashAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
      String shopId, String requestHash, Collection<String> statuses, Instant now);
}
