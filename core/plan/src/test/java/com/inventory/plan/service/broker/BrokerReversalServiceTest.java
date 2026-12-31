package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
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
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
class BrokerReversalServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @Mock private MongoTx mongoTx;
  @Mock private BrokerLedgerGuard guard;
  private boolean inTx;
  @InjectMocks private BrokerReversalService service;

  private static BrokerLedgerRow sale(String id, String broker, BrokerPart part, String amount, BrokerRowState state) {
    return BrokerLedgerRow.builder().id(id).orderId("o1").shopId("s").brokerId(broker).part(part)
        .kind(BrokerRowKind.SALE).amount(new BigDecimal(amount)).state(state).build();
  }

  private static BrokerLedgerRow follow(String ref, BrokerRowKind kind, String step) {
    return BrokerLedgerRow.builder().id("f" + ref + step).orderId("o1").refRowId(ref).kind(kind).step(step).build();
  }

  @SuppressWarnings("unchecked")
  private List<BrokerLedgerRow> inserted(int expected) {
    ArgumentCaptor<List<BrokerLedgerRow>> captor = ArgumentCaptor.forClass(List.class);
    verify(ledger).insert(captor.capture());
    assertThat(captor.getValue()).hasSize(expected);
    return captor.getValue();
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      inTx = true;
      try {
        try {
          return ((Supplier<?>) inv.getArgument(2)).get();
        } catch (IllegalStateException conflict) { // like MongoTx: a write conflict runs the flow again
          return ((Supplier<?>) inv.getArgument(2)).get();
        }
      } finally {
        inTx = false;
      }
    });
  }

  @Test
  void theRowsAreReadAndWrittenInsideTheReversalTransaction() {
    boolean[] readInside = {false};
    when(ledger.findByOrderId("o1")).thenAnswer(inv -> {
      readInside[0] = inTx;
      return List.of(sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE));
    });

    service.reverseForOrder("s", "o1", null);

    assertThat(readInside[0]).isTrue();
    verify(mongoTx).run(eq(MongoTx.BROKER_REVERSAL), eq("s"), any(Supplier.class));
  }

  @Test
  void aFullyPaidSaleGetsOneNegativeRowPerOriginal() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        sale("b", "c", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING)));

    service.reverseForOrder("s", "o1", "admin1");

    List<BrokerLedgerRow> rows = inserted(2);
    assertThat(rows).extracting(BrokerLedgerRow::getRefRowId).containsExactly("a", "b");
    assertThat(rows).extracting(BrokerLedgerRow::getAmount).usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("-100.00"), new BigDecimal("-40.00"));
    assertThat(rows).allSatisfy(r -> {
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.REVERSED);
      assertThat(r.getStep()).isEqualTo(BrokerLedgerRow.STEP_REVERSAL);
      assertThat(r.getOrderId()).isEqualTo("o1");
      assertThat(r.getCreatedById()).isEqualTo("admin1");
    });
    assertThat(rows.get(1).getBrokerId()).isEqualTo("c");
    assertThat(rows.get(1).getPart()).isEqualTo(BrokerPart.TRAINING);
  }

  @Test
  void runningTwiceAddsNone() {
    List<BrokerLedgerRow> existing = new ArrayList<>(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        follow("a", BrokerRowKind.REVERSED, BrokerLedgerRow.STEP_REVERSAL)));
    when(ledger.findByOrderId("o1")).thenReturn(existing);

    service.reverseForOrder("s", "o1", null);

    verify(ledger, never()).insert(anyList());
  }

  @Test
  void forfeitedRowsGetNoReversalButTheOthersDo() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.HELD_REVIEW),
        follow("a", BrokerRowKind.FORFEITED, BrokerLedgerRow.STEP_REVIEW),
        sale("b", "g", BrokerPart.PAYMENT, "10.00", BrokerRowState.AVAILABLE)));

    service.reverseForOrder("s", "o1", null);

    assertThat(inserted(1).get(0).getRefRowId()).isEqualTo("b");
  }

  @Test
  void aReleasedTrainingRowIsReversedToo() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING),
        follow("a", BrokerRowKind.TRAINING_RELEASED, BrokerLedgerRow.STEP_PAYOUT)));

    service.reverseForOrder("s", "o1", null);

    assertThat(inserted(1).get(0).getAmount()).isEqualByComparingTo("-40.00");
  }

  @Test
  void aRaceLostToAnotherReversalIsTreatedAsAlreadyDone() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        sale("b", "g", BrokerPart.PAYMENT, "10.00", BrokerRowState.AVAILABLE)));
    when(ledger.insert(anyList())).thenThrow(new DuplicateKeyException("dup"));

    assertThatCode(() -> service.reverseForOrder("s", "o1", null)).doesNotThrowAnyException();
  }

  @Test
  void anOrderWithNoBrokerRowsIsANoOp() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of());

    service.reverseForOrder("s", "o1", null);

    verify(ledger, never()).insert(anyList());
  }

  @Test
  void theOrderGuardIsWrittenBeforeTheRowsAreReadAndEveryBrokerGuardBeforeTheInsert() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        sale("b", "c", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING)));

    service.reverseForOrder("s", "o1", null);

    InOrder order = inOrder(guard, ledger);
    order.verify(guard).lockOrder("o1");
    order.verify(ledger).findByOrderId("o1");
    order.verify(guard).lockBrokers(java.util.Set.of("g", "c"));
    order.verify(ledger).insert(anyList());
  }

  @Test
  void aWriteConflictOnTheGuardRunsTheFlowAgainAndTheRetrySeesTheOtherFlowsForfeit() {
    int[] locks = {0};
    org.mockito.Mockito.doAnswer(inv -> {
      if (locks[0]++ == 0) {
        throw new IllegalStateException("WriteConflict");
      }
      return null;
    }).when(guard).lockOrder("o1");
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING),
        follow("a", BrokerRowKind.FORFEITED, BrokerLedgerRow.STEP_PAYOUT)));

    service.reverseForOrder("s", "o1", null);

    verify(guard, org.mockito.Mockito.times(2)).lockOrder("o1");
    verify(ledger, org.mockito.Mockito.times(1)).findByOrderId("o1");
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void aVoucherCutIsReversedLikeAnyOtherSaleRow() {
    when(ledger.findByOrderId("o1"))
        .thenReturn(List.of(sale("a", "b1", BrokerPart.VOUCHER_CUT, "169.49", BrokerRowState.AVAILABLE)));

    service.reverseForOrder("s", "o1", null);

    BrokerLedgerRow reversal = inserted(1).get(0);
    assertThat(reversal.getAmount()).isEqualByComparingTo("-169.49");
    assertThat(reversal.getPart()).isEqualTo(BrokerPart.VOUCHER_CUT);
    assertThat(reversal.getBrokerId()).isEqualTo("b1");
    assertThat(reversal.getRefRowId()).isEqualTo("a");
  }
}
