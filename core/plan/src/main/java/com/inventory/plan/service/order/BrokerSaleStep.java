package com.inventory.plan.service.order;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.service.broker.BrokerSaleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Pays the broker chain for a broker-voucher sale. Runs before the referral step so a broker sale
 * supersedes the shop's referral. A failure is logged for an operator rather than failing an order the
 * customer has already been granted.
 */
@Slf4j
@Component
@Order(35)
public class BrokerSaleStep implements OrderFulfilmentStep {

  @Autowired
  private BrokerSaleService saleService;

  @Override
  public void apply(PlanPaymentOrder order) {
    try {
      saleService.recordForOrder(order);
    } catch (RuntimeException e) {
      log.error("Recording the broker sale for order {} failed and needs an operator: {}",
          order.getId(), e.getMessage(), e);
    }
  }
}
