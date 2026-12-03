package com.inventory.plan.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.utils.constants.PlanPaymentConstants;
import org.junit.jupiter.api.Test;

class OrderResultTest {

  @Test
  void everyOrderStatusHasTheResultTheBuyerSees() {
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_FULFILLED)).isEqualTo(OrderResult.SUCCESS);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_CREATED)).isEqualTo(OrderResult.PENDING);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_PAYMENT_PENDING)).isEqualTo(OrderResult.PENDING);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_PAID)).isEqualTo(OrderResult.PROCESSING);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_FULFILMENT_FAILED)).isEqualTo(OrderResult.PROCESSING);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_PAYMENT_FAILED)).isEqualTo(OrderResult.FAILED);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_EXPIRED)).isEqualTo(OrderResult.EXPIRED);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_CANCELLED)).isEqualTo(OrderResult.EXPIRED);
    assertThat(OrderResult.of(null)).isEqualTo(OrderResult.EXPIRED);
    assertThat(OrderResult.of(PlanPaymentConstants.STATUS_REFUNDED)).isEqualTo(OrderResult.REFUNDED);
  }

  @Test
  void onlyOrdersThatCanStillMoveOnTheirOwnArePolled() {
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_CREATED)).isTrue();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_PAYMENT_PENDING)).isTrue();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_PAID)).isTrue();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_FULFILMENT_FAILED)).isFalse();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_FULFILLED)).isFalse();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_PAYMENT_FAILED)).isFalse();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_EXPIRED)).isFalse();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_CANCELLED)).isFalse();
    assertThat(OrderResult.polls(PlanPaymentConstants.STATUS_REFUNDED)).isFalse();
    assertThat(OrderResult.polls(null)).isFalse();
  }
}
