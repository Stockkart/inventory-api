package com.inventory.plan.service.broker;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.mapper.BrokerLedgerMapper;
import com.inventory.plan.rest.dto.response.BrokerReviewResponse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * An admin's training sign-off on one sale (spec 2.1): every TRAINING row still held for the order gets a
 * TRAINING_RELEASED or FORFEITED follow-up (step PAYOUT), written together. The unique
 * {@code (refRowId, step)} index guards two admins acting at once.
 */
@Service
public class BrokerTrainingService {

  static final String REFUNDED = "This order has a refund; resolve the refund before confirming or forfeiting training";
  static final String NOT_AWAITING = "This sale has no training bonus awaiting sign-off: it was already decided, reversed, or never held";

  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private MongoTx mongoTx;
  @Autowired
  private BrokerLedgerGuard guard;
  @Autowired
  private PlanPaymentOrderRepository orders;
  @Autowired
  private AuditService auditService;
  @Autowired
  private BrokerLedgerMapper mapper;

  Clock clock = Clock.systemUTC();

  public void confirm(String adminId, String orderId, String note) {
    decide(adminId, orderId, BrokerRowKind.TRAINING_RELEASED, note, "BROKER_TRAINING_CONFIRMED");
  }

  public void forfeit(String adminId, String orderId, String reason) {
    if (!StringUtils.hasText(reason)) {
      throw new ValidationException("A reason is required to forfeit a training bonus");
    }
    decide(adminId, orderId, BrokerRowKind.FORFEITED, reason, "BROKER_TRAINING_FORFEITED");
  }

  /** Orders with a TRAINING row still waiting for sign-off, oldest first. */
  public List<BrokerReviewResponse> pending() {
    List<BrokerLedgerRow> training = ledger.findByKindAndPart(BrokerRowKind.SALE, BrokerPart.TRAINING);
    if (training.isEmpty()) {
      return List.of();
    }
    Map<String, List<BrokerLedgerRow>> followUps = new HashMap<>();
    ledger.findByRefRowIdIn(training.stream().map(BrokerLedgerRow::getId).toList())
        .forEach(f -> followUps.computeIfAbsent(f.getRefRowId(), k -> new ArrayList<>()).add(f));
    Map<String, List<BrokerLedgerRow>> byOrder = new LinkedHashMap<>();
    training.stream().filter(r -> isHeld(r, followUps))
        .forEach(r -> byOrder.computeIfAbsent(r.getOrderId(), k -> new ArrayList<>()).add(r));
    return byOrder.values().stream().map(rows -> BrokerReviewResponse.builder()
            .orderId(rows.get(0).getOrderId()).shopId(rows.get(0).getShopId())
            .createdAt(rows.stream().map(BrokerLedgerRow::getCreatedAt).filter(Objects::nonNull)
                .min(Comparator.<Instant>naturalOrder()).orElse(null))
            .totalAmount(rows.stream().map(BrokerLedgerRow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
            .rows(rows.stream().map(mapper::toResponse).toList()).build())
        .sorted(Comparator.comparing(BrokerReviewResponse::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
        .toList();
  }

  private static boolean isHeld(BrokerLedgerRow r, Map<String, List<BrokerLedgerRow>> followUps) {
    return BrokerBalanceService.statusOf(r, followUps.getOrDefault(r.getId(), List.of())) == BrokerRowStatus.HELD_TRAINING;
  }

  private void decide(String adminId, String orderId, BrokerRowKind kind, String note, String action) {
    try {
      mongoTx.run(MongoTx.BROKER_REVIEW, orderId, () -> decideInTx(adminId, orderId, kind, note));
    } catch (DuplicateKeyException e) {
      throw new ValidationException("This training bonus was already decided by someone else");
    }
    auditService.record(AuditEntry.builder()
        .actorUserId(adminId)
        .actorType(AuditUserType.ADMIN)
        .action(action)
        .targetType("BROKER_SALE")
        .targetId(orderId)
        .reason(StringUtils.hasText(note) ? note.trim() : null)
        .source(AuditSource.ADMIN_UI)
        .build());
  }

  /** The order's guard is written first, then the refund and the rows are read: a concurrent decision or reversal makes one retry. */
  private List<BrokerLedgerRow> decideInTx(String adminId, String orderId, BrokerRowKind kind, String note) {
    guard.lockOrder(orderId);
    orders.findById(orderId).filter(BrokerTrainingService::refunded).ifPresent(o -> {
      throw new ValidationException(REFUNDED);
    });
    List<BrokerLedgerRow> rows = ledger.findByOrderId(orderId);
    Map<String, List<BrokerLedgerRow>> followUps = new HashMap<>();
    rows.stream().filter(r -> r.getKind() != BrokerRowKind.SALE && r.getRefRowId() != null)
        .forEach(r -> followUps.computeIfAbsent(r.getRefRowId(), k -> new ArrayList<>()).add(r));
    List<BrokerLedgerRow> awaiting = rows.stream()
        .filter(r -> r.getKind() == BrokerRowKind.SALE && r.getPart() == BrokerPart.TRAINING)
        .filter(r -> isHeld(r, followUps)).toList();
    if (awaiting.isEmpty()) {
      throw new ValidationException(NOT_AWAITING);
    }
    return ledger.insert(awaiting.stream().map(r -> BrokerLedgerRow.builder()
        .orderId(r.getOrderId()).shopId(r.getShopId()).brokerId(r.getBrokerId()).part(r.getPart()).kind(kind)
        .amount(r.getAmount()).refRowId(r.getId()).step(BrokerLedgerRow.STEP_PAYOUT)
        .note(StringUtils.hasText(note) ? note.trim() : null).createdAt(clock.instant())
        .createdByType(BrokerLedgerRow.ACTOR_ADMIN).createdById(adminId).build()).toList());
  }

  /** Spec 8.7: a refund (full or part) must be resolved before training is signed off. */
  private static boolean refunded(PlanPaymentOrder order) {
    return (order.getRefundedAmount() != null && order.getRefundedAmount().signum() > 0)
        || order.getRefundedAt() != null || PlanPaymentConstants.STATUS_REFUNDED.equals(order.getStatus());
  }
}
