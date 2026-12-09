package com.inventory.plan.service.broker;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * An admin's decision on a self-sale held for review (spec 8.5, 8.7): one REVIEW_APPROVED or FORFEITED
 * follow-up per held row of the order, written together. The unique {@code (refRowId, step)} index is the
 * guard when two admins act at once.
 */
@Service
public class BrokerReviewService {

  static final String NOT_AWAITING = "This sale is not awaiting review: it was already decided, reversed, or never held";

  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private MongoTx mongoTx;
  @Autowired
  private BrokerLedgerGuard guard;
  @Autowired
  private AuditService auditService;

  Clock clock = Clock.systemUTC();

  public void approve(String adminId, String orderId, String note) {
    decide(adminId, orderId, BrokerRowKind.REVIEW_APPROVED, note, "BROKER_SALE_REVIEW_APPROVED");
  }

  public void forfeit(String adminId, String orderId, String reason) {
    if (!StringUtils.hasText(reason)) {
      throw new ValidationException("A reason is required to forfeit a sale");
    }
    decide(adminId, orderId, BrokerRowKind.FORFEITED, reason, "BROKER_SALE_REVIEW_FORFEITED");
  }

  private void decide(String adminId, String orderId, BrokerRowKind kind, String note, String action) {
    try {
      mongoTx.run(MongoTx.BROKER_REVIEW, orderId, () -> decideInTx(adminId, orderId, kind, note));
    } catch (DuplicateKeyException e) {
      throw new ValidationException("This sale was already decided by someone else");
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

  /** The order's guard is written first, then the rows are read: a concurrent decision or reversal makes one retry. */
  private List<BrokerLedgerRow> decideInTx(String adminId, String orderId, BrokerRowKind kind, String note) {
    guard.lockOrder(orderId);
    List<BrokerLedgerRow> rows = ledger.findByOrderId(orderId);
    Map<String, List<BrokerLedgerRow>> followUps = new HashMap<>();
    rows.stream().filter(r -> r.getKind() != BrokerRowKind.SALE && r.getRefRowId() != null)
        .forEach(r -> followUps.computeIfAbsent(r.getRefRowId(), k -> new ArrayList<>()).add(r));
    List<BrokerLedgerRow> awaiting = rows.stream()
        .filter(r -> r.getKind() == BrokerRowKind.SALE && r.getState() == BrokerRowState.HELD_REVIEW)
        .filter(r -> BrokerBalanceService.statusOf(r, followUps.getOrDefault(r.getId(), List.of()))
            == BrokerRowStatus.HELD_REVIEW)
        .toList();
    if (awaiting.isEmpty()) {
      throw new ValidationException(NOT_AWAITING);
    }
    return ledger.insert(awaiting.stream().map(r -> BrokerLedgerRow.builder()
        .orderId(r.getOrderId()).shopId(r.getShopId()).brokerId(r.getBrokerId()).part(r.getPart()).kind(kind)
        .amount(r.getAmount()).refRowId(r.getId()).step(BrokerLedgerRow.STEP_REVIEW)
        .note(StringUtils.hasText(note) ? note.trim() : null).createdAt(clock.instant())
        .createdByType(BrokerLedgerRow.ACTOR_ADMIN).createdById(adminId).build()).toList());
  }
}
