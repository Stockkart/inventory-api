package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
class BrokerReversalServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @InjectMocks private BrokerReversalService service;

  private static BrokerLedgerRow sale(String id, String broker, BrokerPart part, String amount, BrokerRowState state) {
    return BrokerLedgerRow.builder().id(id).orderId("o1").shopId("s").brokerId(broker).part(part)
        .kind(BrokerRowKind.SALE).amount(new BigDecimal(amount)).state(state).build();
  }

  private static BrokerLedgerRow follow(String ref, BrokerRowKind kind, String step) {
    return BrokerLedgerRow.builder().id("f" + ref + step).orderId("o1").refRowId(ref).kind(kind).step(step).build();
  }

  private List<BrokerLedgerRow> inserted(int times) {
    ArgumentCaptor<BrokerLedgerRow> captor = ArgumentCaptor.forClass(BrokerLedgerRow.class);
    verify(ledger, times(times)).insert(captor.capture());
    return captor.getAllValues();
  }

  @Test
  void aFullyPaidSaleGetsOneNegativeRowPerOriginal() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        sale("b", "c", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING)));

    service.reverseForOrder("o1", "admin1");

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

    service.reverseForOrder("o1", null);

    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
  }

  @Test
  void forfeitedRowsGetNoReversalButTheOthersDo() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.HELD_REVIEW),
        follow("a", BrokerRowKind.FORFEITED, BrokerLedgerRow.STEP_REVIEW),
        sale("b", "g", BrokerPart.PAYMENT, "10.00", BrokerRowState.AVAILABLE)));

    service.reverseForOrder("o1", null);

    assertThat(inserted(1).get(0).getRefRowId()).isEqualTo("b");
  }

  @Test
  void aReleasedTrainingRowIsReversedToo() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING),
        follow("a", BrokerRowKind.TRAINING_RELEASED, BrokerLedgerRow.STEP_PAYOUT)));

    service.reverseForOrder("o1", null);

    assertThat(inserted(1).get(0).getAmount()).isEqualByComparingTo("-40.00");
  }

  @Test
  void aRaceLostOnOneRowDoesNotStopTheOthers() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of(
        sale("a", "g", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE),
        sale("b", "g", BrokerPart.PAYMENT, "10.00", BrokerRowState.AVAILABLE)));
    when(ledger.insert(any(BrokerLedgerRow.class))).thenThrow(new DuplicateKeyException("dup")).thenAnswer(i -> i.getArgument(0));

    service.reverseForOrder("o1", null);

    verify(ledger, times(2)).insert(any(BrokerLedgerRow.class));
  }

  @Test
  void anOrderWithNoBrokerRowsIsANoOp() {
    when(ledger.findByOrderId("o1")).thenReturn(List.of());

    service.reverseForOrder("o1", null);

    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
  }
}
