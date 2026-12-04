package com.inventory.plan.service.receipt;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PlanOrderGstTest {

  private static final BigDecimal RATE = new BigDecimal("18");

  @Test
  void usesTheSplitStoredOnTheOrder() {
    PlanPaymentOrder order = order("9.75");
    order.setTaxableAmount(new BigDecimal("8.26"));
    order.setGstAmount(new BigDecimal("1.49"));
    order.setGstRatePercent(new BigDecimal("12"));

    PlanOrderGst.Split split = new PlanOrderGst(RATE).forOrder(order).orElseThrow();

    assertThat(split.taxable()).isEqualByComparingTo("8.26");
    assertThat(split.gst()).isEqualByComparingTo("1.49");
    assertThat(split.ratePercent()).isEqualByComparingTo("12");
  }

  @Test
  void aStoredSplitWithoutARateUsesTheConfiguredRate() {
    PlanPaymentOrder order = order("9.75");
    order.setTaxableAmount(new BigDecimal("8.26"));
    order.setGstAmount(new BigDecimal("1.49"));

    assertThat(new PlanOrderGst(RATE).forOrder(order).orElseThrow().ratePercent())
        .isEqualByComparingTo("18");
  }

  @Test
  void splitsAnOlderOrderAtTheConfiguredRate() {
    PlanOrderGst.Split split = new PlanOrderGst(RATE).forOrder(order("4899.00")).orElseThrow();

    assertThat(split.taxable()).isEqualByComparingTo("4151.69");
    assertThat(split.gst()).isEqualByComparingTo("747.31");
    assertThat(split.ratePercent()).isEqualByComparingTo("18");
  }

  @Test
  void emptyWhenTheRateIsZero() {
    assertThat(new PlanOrderGst(BigDecimal.ZERO).forOrder(order("4899.00"))).isEqualTo(Optional.empty());
  }

  @Test
  void emptyWhenTheRateIsUnset() {
    assertThat(new PlanOrderGst(null).forOrder(order("4899.00"))).isEqualTo(Optional.empty());
  }

  @Test
  void emptyWhenNothingWasCharged() {
    PlanPaymentOrder order = order("0.00");
    order.setTaxableAmount(BigDecimal.ZERO);
    order.setGstAmount(BigDecimal.ZERO);

    assertThat(new PlanOrderGst(RATE).forOrder(order)).isEqualTo(Optional.empty());
    assertThat(new PlanOrderGst(RATE).forOrder(order(null))).isEqualTo(Optional.empty());
  }

  private static PlanPaymentOrder order(String amount) {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setAmount(amount != null ? new BigDecimal(amount) : null);
    return order;
  }
}
