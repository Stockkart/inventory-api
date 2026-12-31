package com.inventory.plan.service.refund;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.domain.model.EndedStaff;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.service.ShopAddOnService;
import com.inventory.plan.utils.PlanScope;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Ends extra staff bought on other orders with the plan a refund left the shop on, and records what
 * the shop is owed for the years they no longer run. Nothing is paid back here; an operator does that.
 *
 * <p>Runs after {@link PlanRevokeStep}, so the shop's plan end is final, and after {@link
 * AddOnRevokeStep}, so staff bought with the refunded order (already refunded in full) are not owed
 * again. When the shop has moved to another plan it does nothing: the upgrade credited their unused time.
 */
@Component
@Order(15)
@Slf4j
public class StaffTermRefundStep implements OrderRefundStep {

  static final String ACTION = "STAFF_TERM_REFUND_OWED";

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private ShopAddOnService shopAddOnService;

  @Autowired
  private AuditService auditService;

  @Autowired
  private MongoTx mongoTx;

  @Override
  public void reverse(PlanPaymentOrder order) {
    if (order.isAddOnOnly() || order.getPlanId() == null) {
      return;
    }
    Optional<Plan> plan = planRepository.findById(order.getPlanId())
        .filter(found -> PlanScope.isHr(found.getVerticalId()));
    if (plan.isEmpty()) {
      return;
    }
    // together, so a retry after a failure neither loses an amount nor records it twice
    mongoTx.run(MongoTx.PLAN_GRANT, order.getShopId(), () -> endStaff(order, plan.get()));
  }

  private void endStaff(PlanPaymentOrder order, Plan plan) {
    Optional<ShopInfo> shop = shopProvider.getShop(order.getShopId());
    if (shop.isEmpty() || shop.get().planExpiryDate() == null || !order.getPlanId().equals(shop.get().planId())) {
      return;
    }
    shopAddOnService.endStaffWithPlan(order.getShopId(), plan.getCode(), shop.get().planExpiryDate()).stream()
        .filter(ended -> ended.amountOwed().signum() > 0)
        .forEach(ended -> recordOwed(order, ended));
  }

  private void recordOwed(PlanPaymentOrder order, EndedStaff ended) {
    Map<String, Object> after = new LinkedHashMap<>();
    after.put("shopId", order.getShopId());
    after.put("addOnId", ended.addOnId());
    after.put("amountOwed", ended.amountOwed());
    after.put("refundedOrderId", order.getId());
    auditService.record(AuditEntry.builder()
        .actorUserId(order.getRefundedByUserId())
        .action(ACTION)
        .targetType(OrderRefundService.TARGET_TYPE)
        .targetId(ended.sourceOrderId())
        .after(after)
        .reason("Order " + order.getId() + " was refunded, so extra staff paid for longer ended with the plan")
        .source(order.getRefundedByUserId() != null ? AuditSource.ADMIN_UI : AuditSource.SYSTEM)
        .build());
    log.info("Shop {} is owed {} for extra staff of order {} after the refund of {}", order.getShopId(),
        ended.amountOwed(), ended.sourceOrderId(), order.getId());
  }
}
