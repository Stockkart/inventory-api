package com.inventory.plan.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.utils.PlanGstUtils.GstSplit;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PlanOrderMoneyTest {

  private static final BigDecimal EIGHTEEN = new BigDecimal("18");

  private static PlanPaymentOrder order(String amount, String status) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId("o1");
    o.setAmount(new BigDecimal(amount));
    o.setStatus(status);
    return o;
  }

  @Test
  void adminRefundWithNoRefundedAmountCountsTheWholeAmount() {
    PlanPaymentOrder o = order("1180", PlanPaymentConstants.STATUS_REFUNDED);
    o.setRefundSource(RefundSource.ADMIN);

    assertThat(PlanOrderMoney.refundValue(o)).isEqualByComparingTo("1180");
  }

  @Test
  void gatewayDisputeCountsTheWholeAmount() {
    PlanPaymentOrder o = order("1180", PlanPaymentConstants.STATUS_REFUNDED);
    o.setRefundSource(RefundSource.GATEWAY_DISPUTE);

    assertThat(PlanOrderMoney.refundValue(o)).isEqualByComparingTo("1180");
  }

  @Test
  void olderRefundWithoutSourceCountsZero() {
    PlanPaymentOrder o = order("1180", PlanPaymentConstants.STATUS_REFUNDED);

    assertThat(PlanOrderMoney.refundValue(o)).isEqualByComparingTo("0");
  }

  @Test
  void storedSplitIsUsed() {
    PlanPaymentOrder o = order("1180", PlanPaymentConstants.STATUS_PAID);
    o.setTaxableAmount(new BigDecimal("1000"));
    o.setGstAmount(new BigDecimal("180"));

    GstSplit split = PlanOrderMoney.splitOf(o, EIGHTEEN);

    assertThat(split.taxable()).isEqualByComparingTo("1000");
    assertThat(split.gst()).isEqualByComparingTo("180");
    assertThat(PlanOrderMoney.gstEstimated(o)).isFalse();
  }

  @Test
  void missingSplitIsComputedAtTheRateAndFlaggedEstimated() {
    PlanPaymentOrder o = order("1180", PlanPaymentConstants.STATUS_PAID);

    GstSplit split = PlanOrderMoney.splitOf(o, EIGHTEEN);

    assertThat(split.taxable()).isEqualByComparingTo("1000");
    assertThat(split.gst()).isEqualByComparingTo("180");
    assertThat(PlanOrderMoney.gstEstimated(o)).isTrue();
  }

  @Test
  void ordersOwnRateBeatsFallback() {
    PlanPaymentOrder o = order("1120", PlanPaymentConstants.STATUS_PAID);
    o.setGstRatePercent(new BigDecimal("12"));

    GstSplit split = PlanOrderMoney.splitOf(o, EIGHTEEN);

    assertThat(PlanOrderMoney.rateOf(o, EIGHTEEN)).isEqualByComparingTo("12");
    assertThat(split.taxable()).isEqualByComparingTo("1000");
    assertThat(split.gst()).isEqualByComparingTo("120");
  }

  @Test
  void walletIsReturnedOnlyWhenStatusIsRefunded() {
    PlanPaymentOrder refunded = order("1000", PlanPaymentConstants.STATUS_REFUNDED);
    refunded.setWalletCredit(new BigDecimal("500"));
    PlanPaymentOrder partial = order("1000", PlanPaymentConstants.STATUS_FULFILLED);
    partial.setWalletCredit(new BigDecimal("500"));
    partial.setRefundedAmount(new BigDecimal("200"));

    assertThat(PlanOrderMoney.walletReturned(refunded)).isEqualByComparingTo("500");
    assertThat(PlanOrderMoney.walletReturned(partial)).isEqualByComparingTo("0");
    assertThat(PlanOrderMoney.walletAfterRefunds(partial)).isEqualByComparingTo("500");
  }

  @Test
  void partCashPartWalletFullyRefundedLeavesNothing() {
    PlanPaymentOrder o = order("1000", PlanPaymentConstants.STATUS_REFUNDED);
    o.setWalletCredit(new BigDecimal("500"));
    o.setRefundSource(RefundSource.ADMIN);

    assertThat(PlanOrderMoney.cashAfterRefunds(o)).isEqualByComparingTo("0");
    assertThat(PlanOrderMoney.walletAfterRefunds(o)).isEqualByComparingTo("0");
  }

  @Test
  void unrefundedOrderKeepsItsWholeAmountAndLogsNothing() {
    PlanPaymentOrder paid = order("1180", PlanPaymentConstants.STATUS_PAID);
    PlanPaymentOrder fulfilled = order("500", PlanPaymentConstants.STATUS_FULFILLED);

    assertThat(PlanOrderMoney.cashAfterRefunds(paid)).isEqualByComparingTo("1180");
    assertThat(PlanOrderMoney.cashAfterRefunds(fulfilled)).isEqualByComparingTo("500");
  }

  @Test
  void soldStatusesIncludeRefunded() {
    assertThat(PlanOrderMoney.SOLD_STATUSES).containsAll(PlanPaymentConstants.PAID_STATUSES)
        .contains(PlanPaymentConstants.STATUS_REFUNDED);
  }
}
