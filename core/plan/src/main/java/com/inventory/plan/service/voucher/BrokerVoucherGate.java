package com.inventory.plan.service.voucher;

import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherRejection;
import com.inventory.plan.domain.repository.BrokerShopLinkRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.exception.VoucherRejectedException;
import com.inventory.plan.utils.PlanScope;
import com.inventory.plan.utils.PlanVoucherPricing;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Checkout re-check of a broker's voucher against the broker's rights as they are now: the broker may
 * have been suspended, or an ancestor may have narrowed the rights since the voucher was made. One
 * generic message, so a shop learns nothing about brokers. Admin vouchers (no broker)
 * skip it, a broker cut on them included. A broker cannot sell HR plans at all.
 */
@Component
public class BrokerVoucherGate {

  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private BrokerRulesApi brokerRulesApi;
  @Autowired
  private PlanRepository planRepository;
  @Autowired
  private BrokerShopLinkRepository linkRepository;
  @Autowired
  private PlanTransactionRepository transactionRepository;

  /** {@code shopId} may be null (a check without a shop); then only the broker's own standing is checked. */
  public void requireSellable(AddOnVoucher voucher, String shopId) {
    if (voucher.getBrokerId() == null) {
      return;
    }
    if (!sellable(voucher) || notFirstPaidPlan(shopId)) {
      throw new VoucherRejectedException(voucher.getCode(), VoucherRejection.NOT_APPLICABLE_TO_CART,
          "Voucher " + voucher.getCode() + " cannot be used right now");
    }
  }

  /** Spec 8.4: first paid plan only, one broker link per shop ever (the same broker included). */
  private boolean notFirstPaidPlan(String shopId) {
    return shopId != null && (linkRepository.findByShopId(shopId).isPresent()
        || transactionRepository.existsByShopIdAndAmountGreaterThan(shopId, BigDecimal.ZERO));
  }

  private boolean sellable(AddOnVoucher voucher) {
    boolean approved = brokerDirectory.find(voucher.getBrokerId())
        .map(b -> b.status() == BrokerStatus.APPROVED).orElse(false);
    if (!approved || voucher.getPlanCode() == null) {
      return false;
    }
    Optional<Plan> plan = planRepository.findByCode(voucher.getPlanCode());
    Optional<SellRight> right = brokerRulesApi.effectiveSellRights(voucher.getBrokerId()).stream()
        .filter(r -> r.planCode().equals(voucher.getPlanCode())).findFirst();
    if (plan.isEmpty() || right.isEmpty() || PlanScope.isHr(plan.get().getVerticalId())
        || PlanVoucherPricing.planPrice(plan.get()) == null) {
      return false;
    }
    return PlanVoucherPricing.rawDiscount(voucher.getType(), voucher.getValue(), plan.get())
        .compareTo(BrokerVoucherService.maxAmount(plan.get(), right.get())) <= 0;
  }
}
