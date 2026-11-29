package com.inventory.plan.service.order;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Every order status change, each a single conditional update on the current status. A caller that
 * loses a race gets empty/false and re-reads, never overwrites.
 */
@Service
public class PaymentOrderStateService {

  @Autowired
  private MongoTemplate mongoTemplate;

  /** CREATED → PAYMENT_PENDING with the provider order. */
  public Optional<PlanPaymentOrder> attachProviderOrder(String id, String providerOrderId, Instant now) {
    Query query = byIdAndStatus(id, List.of(PlanPaymentConstants.STATUS_CREATED));
    Update update = new Update()
        .set("providerOrderId", providerOrderId)
        .set("status", PlanPaymentConstants.STATUS_PAYMENT_PENDING)
        .set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(query, update, returnNew(), PlanPaymentOrder.class));
  }

  /**
   * A confirmed payment → PAID. Accepted from open states, and from ended-unpaid states as a late
   * payment (flagged in the same update). Returns the paid order, or empty when it was already paid.
   */
  public Optional<PlanPaymentOrder> markPaid(String id, String providerPaymentId, String paymentMethod, Instant now) {
    Optional<PlanPaymentOrder> onTime = transitionToPaid(id, PlanPaymentConstants.OPEN_STATUSES,
        false, providerPaymentId, paymentMethod, now);
    if (onTime.isPresent()) {
      return onTime;
    }
    return transitionToPaid(id, PlanPaymentConstants.UNPAID_ENDED_STATUSES, true,
        providerPaymentId, paymentMethod, now);
  }

  private Optional<PlanPaymentOrder> transitionToPaid(String id, List<String> from, boolean late,
      String providerPaymentId, String paymentMethod, Instant now) {
    Update update = new Update()
        .set("status", PlanPaymentConstants.STATUS_PAID)
        .set("latePayment", late)
        .set("providerPaymentId", providerPaymentId)
        .set("paymentMethod", paymentMethod)
        .set("paidAt", now)
        .set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(byIdAndStatus(id, from), update, returnNew(),
        PlanPaymentOrder.class));
  }

  /**
   * Claims a PAID order for one fulfilment attempt: sets {@code claimedAt}, the status stays PAID.
   * Only an unclaimed order, or one whose claim is older than {@code lease} (a crashed attempt), can
   * be claimed, so the verify call, the webhook and the startup scan never grant the same order at
   * once.
   */
  public Optional<PlanPaymentOrder> claim(String id, Instant now, Duration lease) {
    Query query = new Query(Criteria.where("_id").is(id)
        .and("status").is(PlanPaymentConstants.STATUS_PAID)
        .orOperator(
            Criteria.where("claimedAt").is(null),
            Criteria.where("claimedAt").lt(now.minus(lease))));
    Update update = new Update()
        .set("claimedAt", now)
        .inc("fulfilmentAttempts", 1)
        .set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(query, update, returnNew(), PlanPaymentOrder.class));
  }

  /** PAID under this claim → FULFILLED. */
  public boolean complete(String id, Instant claimedAt, Instant now) {
    Update update = new Update()
        .set("status", PlanPaymentConstants.STATUS_FULFILLED)
        .set("fulfilledAt", now)
        .set("updatedAt", now)
        .unset("failureReason");
    return mongoTemplate.updateFirst(byClaim(id, claimedAt), update, PlanPaymentOrder.class)
        .getModifiedCount() > 0;
  }

  /** PAID under this claim → FULFILMENT_FAILED, for an operator. */
  public boolean failFulfilment(String id, Instant claimedAt, String reason, Instant now) {
    Update update = new Update()
        .set("status", PlanPaymentConstants.STATUS_FULFILMENT_FAILED)
        .set("failureReason", reason)
        .set("updatedAt", now);
    return mongoTemplate.updateFirst(byClaim(id, claimedAt), update, PlanPaymentOrder.class)
        .getModifiedCount() > 0;
  }

  /**
   * Records why this attempt failed and drops the claim, so the next startup scan
   * ({@link PaidOrderRecovery}) can retry it at once.
   */
  public void recordAttemptFailure(String id, Instant claimedAt, String reason, Instant now) {
    mongoTemplate.updateFirst(byClaim(id, claimedAt),
        new Update().set("failureReason", reason).unset("claimedAt").set("updatedAt", now),
        PlanPaymentOrder.class);
  }

  /** An open order → {@code status} (PAYMENT_FAILED, EXPIRED or CANCELLED). */
  public boolean endUnpaid(String id, String status, String reason, Instant now) {
    Update update = new Update().set("status", status).set("updatedAt", now);
    if (reason != null) {
      update.set("failureReason", reason);
    }
    return mongoTemplate.updateFirst(byIdAndStatus(id, PlanPaymentConstants.OPEN_STATUSES), update,
        PlanPaymentOrder.class).getModifiedCount() > 0;
  }

  /**
   * Counts a gateway refund into refundedAmount, once per refund id. Returns the updated order, or
   * empty when that refund was already counted.
   */
  public Optional<PlanPaymentOrder> recordGatewayRefund(String id, String refundId, BigDecimal amount, Instant now) {
    Query query = new Query(Criteria.where("_id").is(id).and("refundIds").ne(refundId));
    Update update = new Update()
        .inc("refundedAmount", amount)
        .addToSet("refundIds", refundId)
        .set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(query, update, returnNew(), PlanPaymentOrder.class));
  }

  /**
   * A refundable order → REFUNDED. Empty when it is not refundable (or already refunded), including a
   * PAID order an attempt is granting right now (claimedAt set).
   */
  public Optional<PlanPaymentOrder> markRefunded(String id, RefundSource source, String reason,
      String actorUserId, Instant now) {
    Update update = new Update()
        .set("status", PlanPaymentConstants.STATUS_REFUNDED)
        .set("refundedAt", now)
        .set("refundSource", source)
        .set("refundReason", reason)
        .set("refundedByUserId", actorUserId)
        .set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(
        refundable(id), update, returnNew(), PlanPaymentOrder.class));
  }

  /**
   * Marks an ended-unpaid order's reservations as released, only while it is still ended and not
   * yet released. A late payment moves the order to PAID first, after which this returns false and
   * nothing is given back. True: the caller must release now.
   */
  public boolean markReservationsReleased(String id, Instant now) {
    Query query = byIdAndStatus(id, PlanPaymentConstants.UNPAID_ENDED_STATUSES);
    query.addCriteria(Criteria.where("reservationsReleasedAt").is(null));
    Update update = new Update().set("reservationsReleasedAt", now).set("updatedAt", now);
    return mongoTemplate.updateFirst(query, update, PlanPaymentOrder.class).getModifiedCount() > 0;
  }

  /**
   * Open orders past their expiry, oldest expiry first (served by index status_expiresAt). Orders
   * from before expiresAt existed use createdAt + ttl.
   */
  public List<PlanPaymentOrder> findExpirable(Instant now, Duration ttl, int limit) {
    Query query = new Query(Criteria.where("status").in(PlanPaymentConstants.OPEN_STATUSES).orOperator(
        Criteria.where("expiresAt").lt(now),
        Criteria.where("expiresAt").is(null).and("createdAt").lt(now.minus(ttl))))
        .with(Sort.by("expiresAt"))
        .limit(limit);
    return mongoTemplate.find(query, PlanPaymentOrder.class);
  }

  /**
   * PAID orders whose plan has not been granted yet (the filter uses index status_paidAt).
   * {@code afterId} pages through them; pass null for the first page.
   */
  public List<PlanPaymentOrder> findPaidNotFulfilled(String afterId, int limit) {
    Criteria criteria = Criteria.where("status").is(PlanPaymentConstants.STATUS_PAID);
    if (afterId != null) {
      criteria = criteria.and("_id").gt(afterId);
    }
    Query query = new Query(criteria).with(Sort.by("_id")).limit(limit);
    return mongoTemplate.find(query, PlanPaymentOrder.class);
  }

  private static Query refundable(String id) {
    return new Query(Criteria.where("_id").is(id)
        .and("status").in(PlanPaymentConstants.REFUNDABLE_STATUSES)
        .orOperator(
            Criteria.where("status").ne(PlanPaymentConstants.STATUS_PAID),
            Criteria.where("claimedAt").is(null)));
  }

  /** A PAID order an attempt is granting right now; it cannot be refunded until that settles. */
  public static boolean beingGranted(PlanPaymentOrder order) {
    return PlanPaymentConstants.STATUS_PAID.equals(order.getStatus()) && order.getClaimedAt() != null;
  }

  private static Query byIdAndStatus(String id, List<String> statuses) {
    return new Query(Criteria.where("_id").is(id).and("status").in(statuses));
  }

  private static Query byClaim(String id, Instant claimedAt) {
    return new Query(Criteria.where("_id").is(id)
        .and("status").is(PlanPaymentConstants.STATUS_PAID)
        .and("claimedAt").is(claimedAt));
  }

  private static FindAndModifyOptions returnNew() {
    return FindAndModifyOptions.options().returnNew(true);
  }
}
