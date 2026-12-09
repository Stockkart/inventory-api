package com.inventory.plan.service.refund;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.service.broker.BrokerReversalService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Takes back what the broker chain earned on this order (lost chargeback or exceptional refund). */
@Component
@Order(35)
public class BrokerSaleReversalStep implements OrderRefundStep {

  @Autowired
  private BrokerReversalService reversalService;

  @Override
  public void reverse(PlanPaymentOrder order) {
    reversalService.reverseForOrder(order.getShopId(), order.getId(), order.getRefundedByUserId());
  }
}
