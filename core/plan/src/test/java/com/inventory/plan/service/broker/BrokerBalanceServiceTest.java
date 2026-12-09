package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.service.broker.BrokerBalanceService.BrokerBalance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerBalanceServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @InjectMocks private BrokerBalanceService service;

  private static BigDecimal d(String v) {
    return new BigDecimal(v);
  }

  private static BrokerLedgerRow sale(String id, BrokerPart part, String amount, BrokerRowState state, long at) {
    return BrokerLedgerRow.builder().id(id).orderId("o-" + id).shopId("s").brokerId("b").part(part)
        .kind(BrokerRowKind.SALE).amount(d(amount)).state(state).createdAt(Instant.ofEpochSecond(at)).build();
  }

  private static BrokerLedgerRow follow(String ref, BrokerRowKind kind, String step, String amount) {
    return BrokerLedgerRow.builder().id("f-" + ref + step).refRowId(ref).kind(kind).step(step)
        .brokerId("b").amount(d(amount)).build();
  }

  @Test
  void bucketsFollowEachRowsFollowUps() {
    List<BrokerLedgerRow> rows = new ArrayList<>(List.of(
        sale("avail", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE, 1),
        sale("train", BrokerPart.TRAINING, "40.00", BrokerRowState.HELD_TRAINING, 2),
        sale("trainReleased", BrokerPart.TRAINING, "10.00", BrokerRowState.HELD_TRAINING, 3),
        sale("review", BrokerPart.MARGIN, "30.00", BrokerRowState.HELD_REVIEW, 4),
        sale("reviewOk", BrokerPart.PAYMENT, "20.00", BrokerRowState.HELD_REVIEW, 5),
        sale("reviewOkTraining", BrokerPart.TRAINING, "7.00", BrokerRowState.HELD_REVIEW, 6),
        sale("forfeited", BrokerPart.MARGIN, "50.00", BrokerRowState.AVAILABLE, 7),
        sale("reversed", BrokerPart.MARGIN, "60.00", BrokerRowState.AVAILABLE, 8)));
    rows.add(follow("trainReleased", BrokerRowKind.TRAINING_RELEASED, BrokerLedgerRow.STEP_PAYOUT, "10.00"));
    rows.add(follow("reviewOk", BrokerRowKind.REVIEW_APPROVED, BrokerLedgerRow.STEP_REVIEW, "20.00"));
    rows.add(follow("reviewOkTraining", BrokerRowKind.REVIEW_APPROVED, BrokerLedgerRow.STEP_REVIEW, "7.00"));
    rows.add(follow("forfeited", BrokerRowKind.FORFEITED, BrokerLedgerRow.STEP_REVIEW, "50.00"));
    rows.add(follow("reversed", BrokerRowKind.REVERSED, BrokerLedgerRow.STEP_REVERSAL, "-60.00"));
    when(ledger.findByBrokerId("b")).thenReturn(rows);

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("130.00");
    assertThat(balance.heldTraining()).isEqualByComparingTo("47.00");
    assertThat(balance.heldReview()).isEqualByComparingTo("30.00");
    assertThat(balance.reversedTotal()).isEqualByComparingTo("-60.00");
  }

  @Test
  void aReversalWhoseSaleIsNotInTheLedgerSubtractsFromAvailableAndMayGoNegative() {
    when(ledger.findByBrokerId("b")).thenReturn(List.of(
        follow("gone", BrokerRowKind.REVERSED, BrokerLedgerRow.STEP_REVERSAL, "-25.00")));

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("-25.00");
    assertThat(balance.reversedTotal()).isEqualByComparingTo("-25.00");
  }

  @Test
  void aBrokerWithNoRowsHasZeros() {
    when(ledger.findByBrokerId("b")).thenReturn(List.of());

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("0");
    assertThat(balance.heldTraining()).isEqualByComparingTo("0");
    assertThat(balance.heldReview()).isEqualByComparingTo("0");
    assertThat(balance.reversedTotal()).isEqualByComparingTo("0");
  }

  @Test
  void earningsListSaleRowsNewestFirstWithDerivedStatusAndPage() {
    when(ledger.findByBrokerId("b")).thenReturn(List.of(
        sale("old", BrokerPart.MARGIN, "1.00", BrokerRowState.AVAILABLE, 1),
        sale("mid", BrokerPart.PAYMENT, "2.00", BrokerRowState.AVAILABLE, 2),
        sale("new", BrokerPart.TRAINING, "3.00", BrokerRowState.HELD_TRAINING, 3),
        follow("mid", BrokerRowKind.REVERSED, BrokerLedgerRow.STEP_REVERSAL, "-2.00")));

    assertThat(service.earnings("b", 0, 2)).extracting(BrokerBalanceService.EarningRow::rowId)
        .containsExactly("new", "mid");
    assertThat(service.earnings("b", 0, 2).get(1).status()).isEqualTo(BrokerRowStatus.REVERSED);
    assertThat(service.earnings("b", 1, 2)).extracting(BrokerBalanceService.EarningRow::rowId)
        .containsExactly("old");
  }

  private static BrokerLedgerRow hold(String id, String amount) {
    return BrokerLedgerRow.builder().id(id).brokerId("b").kind(BrokerRowKind.WITHDRAWAL_HOLD).amount(d(amount)).build();
  }

  @Test
  void anOpenHoldComesOffAvailableAndShowsAsPending() {
    when(ledger.findByBrokerId("b")).thenReturn(new ArrayList<>(List.of(
        sale("a", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE, 1), hold("h", "-60.00"))));

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("40.00");
    assertThat(balance.withdrawalPending()).isEqualByComparingTo("60.00");
    assertThat(balance.withdrawnTotal()).isEqualByComparingTo("0.00");
  }

  @Test
  void aPaidHoldStaysSubtractedAndCountsAsWithdrawn() {
    when(ledger.findByBrokerId("b")).thenReturn(new ArrayList<>(List.of(
        sale("a", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE, 1), hold("h", "-60.00"),
        follow("h", BrokerRowKind.WITHDRAWAL_PAID, BrokerLedgerRow.STEP_WITHDRAWAL_DECISION, "60.00"))));

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("40.00");
    assertThat(balance.withdrawalPending()).isEqualByComparingTo("0.00");
    assertThat(balance.withdrawnTotal()).isEqualByComparingTo("60.00");
  }

  @Test
  void aReleasedHoldGivesTheAmountBackExactlyOnce() {
    when(ledger.findByBrokerId("b")).thenReturn(new ArrayList<>(List.of(
        sale("a", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE, 1), hold("h", "-60.00"),
        follow("h", BrokerRowKind.WITHDRAWAL_RELEASED, BrokerLedgerRow.STEP_WITHDRAWAL_DECISION, "60.00"))));

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("100.00");
    assertThat(balance.withdrawalPending()).isEqualByComparingTo("0.00");
    assertThat(balance.withdrawnTotal()).isEqualByComparingTo("0.00");
  }

  @Test
  void aSaleReversedAfterItWasPaidOutLeavesDebt() {
    when(ledger.findByBrokerId("b")).thenReturn(new ArrayList<>(List.of(
        sale("a", BrokerPart.MARGIN, "100.00", BrokerRowState.AVAILABLE, 1), hold("h", "-100.00"),
        follow("h", BrokerRowKind.WITHDRAWAL_PAID, BrokerLedgerRow.STEP_WITHDRAWAL_DECISION, "100.00"),
        follow("a", BrokerRowKind.REVERSED, BrokerLedgerRow.STEP_REVERSAL, "-100.00"))));

    BrokerBalance balance = service.balance("b");

    assertThat(balance.available()).isEqualByComparingTo("-100.00");
    assertThat(balance.debt()).isEqualByComparingTo("100.00");
  }
}
