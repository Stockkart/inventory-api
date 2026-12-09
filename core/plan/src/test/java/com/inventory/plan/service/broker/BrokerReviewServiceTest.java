package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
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
class BrokerReviewServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @Mock private MongoTx mongoTx;
  @Mock private BrokerLedgerGuard guard;
  @Mock private AuditService auditService;
  @InjectMocks private BrokerReviewService service;

  private final List<BrokerLedgerRow> held = new ArrayList<>();

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
    held.add(sale("a", BrokerPart.MARGIN, "100.00"));
    held.add(sale("b", BrokerPart.TRAINING, "40.00"));
    when(ledger.findByOrderId("o1")).thenAnswer(inv -> new ArrayList<>(held));
  }

  private static BrokerLedgerRow sale(String id, BrokerPart part, String amount) {
    return BrokerLedgerRow.builder().id(id).orderId("o1").shopId("s").brokerId("g").part(part)
        .kind(BrokerRowKind.SALE).amount(new BigDecimal(amount)).state(BrokerRowState.HELD_REVIEW).build();
  }

  @SuppressWarnings("unchecked")
  private List<BrokerLedgerRow> inserted() {
    ArgumentCaptor<List<BrokerLedgerRow>> captor = ArgumentCaptor.forClass(List.class);
    verify(ledger).insert(captor.capture());
    return captor.getValue();
  }

  @Test
  void theRowsAreReadInsideTheReviewTransaction() {
    boolean[] readInside = {false};
    boolean[] flag = {false};
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      flag[0] = true;
      try {
        return ((Supplier<?>) inv.getArgument(2)).get();
      } finally {
        flag[0] = false;
      }
    });
    when(ledger.findByOrderId("o1")).thenAnswer(inv -> {
      readInside[0] = flag[0];
      return new ArrayList<>(held);
    });

    service.approve("a1", "o1", null);

    assertThat(readInside[0]).isTrue();
  }

  @Test
  void approveInsertsOneFollowUpPerHeldRowAndMarginBecomesAvailableWhileTrainingStaysHeld() {
    service.approve("admin1", "o1", "looks fine");

    List<BrokerLedgerRow> rows = inserted();
    assertThat(rows).hasSize(2).allSatisfy(r -> {
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.REVIEW_APPROVED);
      assertThat(r.getStep()).isEqualTo(BrokerLedgerRow.STEP_REVIEW);
      assertThat(r.getCreatedById()).isEqualTo("admin1");
      assertThat(r.getCreatedByType()).isEqualTo(BrokerLedgerRow.ACTOR_ADMIN);
    });
    assertThat(BrokerBalanceService.statusOf(held.get(0), List.of(rows.get(0)))).isEqualTo(BrokerRowStatus.AVAILABLE);
    assertThat(BrokerBalanceService.statusOf(held.get(1), List.of(rows.get(1)))).isEqualTo(BrokerRowStatus.HELD_TRAINING);
    verify(mongoTx).run(any(), any(), any(Supplier.class));
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_SALE_REVIEW_APPROVED");
  }

  @Test
  void forfeitInsertsForfeitedRowsAndTheAmountsLeaveEveryBucket() {
    service.forfeit("admin1", "o1", "same person");

    List<BrokerLedgerRow> rows = inserted();
    assertThat(rows).allSatisfy(r -> assertThat(r.getKind()).isEqualTo(BrokerRowKind.FORFEITED));
    assertThat(BrokerBalanceService.statusOf(held.get(0), List.of(rows.get(0)))).isEqualTo(BrokerRowStatus.FORFEITED);
    assertThat(BrokerBalanceService.statusOf(held.get(1), List.of(rows.get(1)))).isEqualTo(BrokerRowStatus.FORFEITED);
    assertThat(rows.get(0).getNote()).isEqualTo("same person");
  }

  @Test
  void forfeitNeedsAReason() {
    assertThatThrownBy(() -> service.forfeit("admin1", "o1", "  ")).isInstanceOf(ValidationException.class);
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void decidingTwiceIsRefused() {
    held.add(BrokerLedgerRow.builder().id("fa").refRowId("a").kind(BrokerRowKind.REVIEW_APPROVED)
        .step(BrokerLedgerRow.STEP_REVIEW).build());
    held.add(BrokerLedgerRow.builder().id("fb").refRowId("b").kind(BrokerRowKind.REVIEW_APPROVED)
        .step(BrokerLedgerRow.STEP_REVIEW).build());

    assertThatThrownBy(() -> service.approve("admin1", "o1", null)).isInstanceOf(ValidationException.class);
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void anOrderWithNoHeldRowsIsRefused() {
    held.clear();
    held.add(BrokerLedgerRow.builder().id("x").orderId("o1").kind(BrokerRowKind.SALE).state(BrokerRowState.AVAILABLE)
        .part(BrokerPart.MARGIN).amount(BigDecimal.TEN).build());

    assertThatThrownBy(() -> service.approve("admin1", "o1", null)).isInstanceOf(ValidationException.class);
  }

  @Test
  void aSecondAdminLosingTheRaceSeesAlreadyDecided() {
    when(ledger.insert(anyList())).thenThrow(new DuplicateKeyException("dup"));

    assertThatThrownBy(() -> service.approve("admin2", "o1", null))
        .isInstanceOf(ValidationException.class).hasMessageContaining("already");
  }

  @Test
  void theOrderGuardIsWrittenBeforeTheRowsAreRead() {
    service.approve("a1", "o1", null);

    InOrder order = inOrder(guard, ledger);
    order.verify(guard).lockOrder("o1");
    order.verify(ledger).findByOrderId("o1");
    order.verify(ledger).insert(anyList());
  }

  @Test
  @SuppressWarnings("unchecked")
  void aWriteConflictRunsTheDecisionAgainAndTheRetryFindsNothingLeftToDecide() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      try {
        return ((Supplier<?>) inv.getArgument(2)).get();
      } catch (IllegalStateException conflict) {
        return ((Supplier<?>) inv.getArgument(2)).get();
      }
    });
    int[] locks = {0};
    org.mockito.Mockito.doAnswer(inv -> {
      if (locks[0]++ == 0) {
        for (String ref : List.of("a", "b")) {
          held.add(BrokerLedgerRow.builder().id("r" + ref).orderId("o1").refRowId(ref).kind(BrokerRowKind.REVERSED)
              .step(BrokerLedgerRow.STEP_REVERSAL).build());
        }
        throw new IllegalStateException("WriteConflict");
      }
      return null;
    }).when(guard).lockOrder("o1");

    assertThatThrownBy(() -> service.approve("a1", "o1", null))
        .isInstanceOf(ValidationException.class).hasMessage(BrokerReviewService.NOT_AWAITING);
    verify(ledger, never()).insert(anyList());
  }
}
