package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.rest.dto.response.BrokerReviewResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerTrainingServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @Mock private MongoTx mongoTx;
  @Mock private BrokerLedgerGuard guard;
  @Mock private AuditService auditService;
  @Mock private PlanPaymentOrderRepository orders;
  @org.mockito.Spy private com.inventory.plan.mapper.BrokerLedgerMapper mapper =
      org.mapstruct.factory.Mappers.getMapper(com.inventory.plan.mapper.BrokerLedgerMapper.class);
  @InjectMocks private BrokerTrainingService service;

  private final List<BrokerLedgerRow> rows = new ArrayList<>();

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      try {
        return ((Supplier<?>) inv.getArgument(2)).get();
      } catch (IllegalStateException conflict) { // like MongoTx: a write conflict runs the flow again
        return ((Supplier<?>) inv.getArgument(2)).get();
      }
    });
    rows.add(sale("m", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE));
    rows.add(sale("t1", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING));
    rows.add(sale("t2", BrokerPart.TRAINING, "10.00", BrokerRowState.HELD_TRAINING));
    when(ledger.findByOrderId("o1")).thenAnswer(inv -> new ArrayList<>(rows));
    when(ledger.findByKindAndPart(BrokerRowKind.SALE, BrokerPart.TRAINING))
        .thenAnswer(inv -> rows.stream().filter(r -> r.getKind() == BrokerRowKind.SALE
            && r.getPart() == BrokerPart.TRAINING).toList());
    when(ledger.findByRefRowIdIn(anyCollection())).thenAnswer(inv -> rows.stream()
        .filter(r -> r.getRefRowId() != null && ((java.util.Collection<?>) inv.getArgument(0)).contains(r.getRefRowId()))
        .toList());
  }

  private static BrokerLedgerRow sale(String id, BrokerPart part, String amount, BrokerRowState state) {
    return BrokerLedgerRow.builder().id(id).orderId("o1").shopId("s").brokerId("g").part(part)
        .kind(BrokerRowKind.SALE).amount(new BigDecimal(amount)).state(state)
        .createdAt(Instant.parse("2026-12-01T00:00:00Z")).build();
  }

  private static BrokerLedgerRow followUp(String ref, BrokerRowKind kind) {
    return BrokerLedgerRow.builder().id("f" + ref).orderId("o1").refRowId(ref).kind(kind)
        .step(kind == BrokerRowKind.REVERSED ? BrokerLedgerRow.STEP_REVERSAL : BrokerLedgerRow.STEP_PAYOUT).build();
  }

  @SuppressWarnings("unchecked")
  private List<BrokerLedgerRow> inserted() {
    ArgumentCaptor<List<BrokerLedgerRow>> captor = ArgumentCaptor.forClass(List.class);
    verify(ledger).insert(captor.capture());
    return captor.getValue();
  }

  private void refunded(PlanPaymentOrder order) {
    when(orders.findById("o1")).thenReturn(Optional.of(order));
  }

  @Test
  void aRefundedOrCpartlyRefundedOrderCannotBeConfirmedOrForfeited() {
    PlanPaymentOrder partly = new PlanPaymentOrder();
    partly.setRefundedAmount(new BigDecimal("100.00"));
    PlanPaymentOrder stamped = new PlanPaymentOrder();
    stamped.setRefundedAt(Instant.parse("2026-12-02T00:00:00Z"));
    PlanPaymentOrder status = new PlanPaymentOrder();
    status.setStatus("REFUNDED");
    for (PlanPaymentOrder order : List.of(partly, stamped, status)) {
      refunded(order);
      assertThatThrownBy(() -> service.confirm("admin1", "o1", null)).isInstanceOf(ValidationException.class)
          .hasMessageContaining("refund");
      assertThatThrownBy(() -> service.forfeit("admin1", "o1", "no show")).isInstanceOf(ValidationException.class)
          .hasMessageContaining("refund");
    }
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void theRowsAndTheRefundStateAreReadInsideTheTransaction() {
    boolean[] flag = {false};
    boolean[] rowsInside = {false};
    boolean[] orderInside = {false};
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      flag[0] = true;
      try {
        return ((Supplier<?>) inv.getArgument(2)).get();
      } finally {
        flag[0] = false;
      }
    });
    when(ledger.findByOrderId("o1")).thenAnswer(inv -> {
      rowsInside[0] = flag[0];
      return new ArrayList<>(rows);
    });
    when(orders.findById("o1")).thenAnswer(inv -> {
      orderInside[0] = flag[0];
      return Optional.of(new PlanPaymentOrder());
    });

    service.confirm("admin1", "o1", null);

    assertThat(rowsInside[0]).isTrue();
    assertThat(orderInside[0]).isTrue();
  }

  @Test
  void confirmReleasesEveryHeldTrainingRowAndLeavesOthersAlone() {
    service.confirm("admin1", "o1", "attended");

    List<BrokerLedgerRow> out = inserted();
    assertThat(out).hasSize(2).allSatisfy(r -> {
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.TRAINING_RELEASED);
      assertThat(r.getStep()).isEqualTo(BrokerLedgerRow.STEP_PAYOUT);
      assertThat(r.getCreatedById()).isEqualTo("admin1");
      assertThat(r.getNote()).isEqualTo("attended");
    });
    assertThat(out).extracting(BrokerLedgerRow::getRefRowId).containsExactlyInAnyOrder("t1", "t2");
    assertThat(BrokerBalanceService.statusOf(rows.get(1), List.of(out.get(0)))).isEqualTo(BrokerRowStatus.AVAILABLE);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_TRAINING_CONFIRMED");
  }

  @Test
  void confirmTwiceIsRefused() {
    rows.add(followUp("t1", BrokerRowKind.TRAINING_RELEASED));
    rows.add(followUp("t2", BrokerRowKind.TRAINING_RELEASED));

    assertThatThrownBy(() -> service.confirm("admin1", "o1", null)).isInstanceOf(ValidationException.class);
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void confirmAfterReversalIsRefused() {
    rows.add(followUp("t1", BrokerRowKind.REVERSED));
    rows.add(followUp("t2", BrokerRowKind.REVERSED));

    assertThatThrownBy(() -> service.confirm("admin1", "o1", null)).isInstanceOf(ValidationException.class);
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void aReviewedSelfSaleTrainingRowIsReleasedButAnUnreviewedOneIsNot() {
    rows.clear();
    rows.add(sale("t1", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_REVIEW));
    assertThatThrownBy(() -> service.confirm("admin1", "o1", null)).isInstanceOf(ValidationException.class);

    rows.add(BrokerLedgerRow.builder().id("r1").refRowId("t1").kind(BrokerRowKind.REVIEW_APPROVED)
        .step(BrokerLedgerRow.STEP_REVIEW).build());
    service.confirm("admin1", "o1", null);
    assertThat(inserted()).extracting(BrokerLedgerRow::getRefRowId).containsExactly("t1");
  }

  @Test
  void forfeitInsertsForfeitedRowsAndNeedsAReason() {
    assertThatThrownBy(() -> service.forfeit("admin1", "o1", " ")).isInstanceOf(ValidationException.class);
    verify(ledger, never()).insert(anyList());

    service.forfeit("admin1", "o1", "never trained");

    List<BrokerLedgerRow> out = inserted();
    assertThat(out).hasSize(2).allSatisfy(r -> {
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.FORFEITED);
      assertThat(r.getStep()).isEqualTo(BrokerLedgerRow.STEP_PAYOUT);
    });
    assertThat(BrokerBalanceService.statusOf(rows.get(1), List.of(out.get(0)))).isEqualTo(BrokerRowStatus.FORFEITED);
  }

  @Test
  void aSecondAdminLosingTheRaceSeesAlreadyDecided() {
    when(ledger.insert(anyList())).thenThrow(new DuplicateKeyException("dup"));

    assertThatThrownBy(() -> service.confirm("admin2", "o1", null))
        .isInstanceOf(ValidationException.class).hasMessageContaining("already");
  }

  @Test
  void pendingListHoldsOnlyUndecidedOrders() {
    rows.add(BrokerLedgerRow.builder().id("t3").orderId("o2").shopId("s2").brokerId("g").part(BrokerPart.TRAINING)
        .kind(BrokerRowKind.SALE).amount(new BigDecimal("5.00")).state(BrokerRowState.HELD_TRAINING)
        .createdAt(Instant.parse("2026-12-02T00:00:00Z")).build());
    rows.add(followUp("t3", BrokerRowKind.TRAINING_RELEASED));

    List<BrokerReviewResponse> pending = service.pending();

    assertThat(pending).hasSize(1);
    assertThat(pending.get(0).getOrderId()).isEqualTo("o1");
    assertThat(pending.get(0).getTotalAmount()).isEqualByComparingTo("50.00");
    assertThat(pending.get(0).getRows()).hasSize(2);
  }

  @Test
  void theOrderGuardIsWrittenBeforeTheOrderAndTheRowsAreRead() {
    service.confirm("admin1", "o1", null);

    InOrder order = inOrder(guard, orders, ledger);
    order.verify(guard).lockOrder("o1");
    order.verify(orders).findById("o1");
    order.verify(ledger).findByOrderId("o1");
    order.verify(ledger).insert(anyList());
  }

  @Test
  void aWriteConflictRunsTheDecisionAgainAndTheRetrySeesTheReversal() {
    int[] locks = {0};
    org.mockito.Mockito.doAnswer(inv -> {
      if (locks[0]++ == 0) {
        rows.add(followUp("t1", BrokerRowKind.REVERSED));
        rows.add(followUp("t2", BrokerRowKind.REVERSED));
        throw new IllegalStateException("WriteConflict");
      }
      return null;
    }).when(guard).lockOrder("o1");

    assertThatThrownBy(() -> service.confirm("admin1", "o1", null)).isInstanceOf(ValidationException.class)
        .hasMessage(BrokerTrainingService.NOT_AWAITING);
    verify(ledger, never()).insert(anyList());
  }
}
