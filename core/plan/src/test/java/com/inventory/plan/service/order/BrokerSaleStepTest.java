package com.inventory.plan.service.order;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.service.broker.BrokerSaleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.Order;

@ExtendWith(MockitoExtension.class)
class BrokerSaleStepTest {

  @Mock private BrokerSaleService saleService;
  @InjectMocks private BrokerSaleStep step;

  @Test
  void aFailureIsRethrownSoFulfilmentRetriesTheOrder() {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId("o1");
    doThrow(new IllegalStateException("db down")).when(saleService).recordForOrder(order);

    assertThatThrownBy(() -> step.apply(order)).isInstanceOf(IllegalStateException.class).hasMessage("db down");
    verify(saleService).recordForOrder(order);
  }

  @Test
  void runsBeforeTheReferralStep() {
    org.assertj.core.api.Assertions.assertThat(BrokerSaleStep.class.getAnnotation(Order.class).value())
        .isLessThan(ReferralRewardStep.class.getAnnotation(Order.class).value());
  }
}
