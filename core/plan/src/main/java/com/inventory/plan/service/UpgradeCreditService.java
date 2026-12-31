package com.inventory.plan.service;

import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.UpgradeCredit;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.utils.PlanOptions;
import com.inventory.plan.utils.PlanScope;
import com.inventory.plan.utils.constants.PricingConstants;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/**
 * The credit a shop gets for the unused days of its current paid plan when it upgrades mid-term
 * (owner decision 2026-11-29). Read-only.
 *
 * <p>The credit is what the shop actually paid for the plan (the PLAN line of each paid term, after
 * vouchers; wallet credit counts as paid) times the share of that term not used yet. A term bought
 * as an early renewal that has not started yet counts in full. Terms granted by an admin (amount
 * zero) and refunded terms give nothing. A shop with no payment record gets no credit. On an HR plan
 * the unused share of paid extra staff is credited the same way.
 */
@Service
public class UpgradeCreditService {

  private static final Duration DAY = Duration.ofDays(1);

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  @Autowired
  private EffectivePlanResolver effectivePlanResolver;

  @Autowired
  private ShopAddOnRepository shopAddOnRepository;

  /**
   * The credit for buying {@code target} now, or empty when it is not an upgrade of a paid plan with
   * days left, or nothing paid is left unused.
   */
  public Optional<UpgradeCredit> creditFor(String shopId, Plan target, Instant now) {
    Optional<ShopInfo> shop = shopProvider.getShop(shopId);
    if (shop.isEmpty() || shop.get().planId() == null || shop.get().planExpiryDate() == null
        || !shop.get().planExpiryDate().isAfter(now)) {
      return Optional.empty();
    }
    Optional<Plan> current = planRepository.findById(shop.get().planId());
    if (current.isEmpty()
        || !PlanOptions.isUpgrade(effectivePlanResolver.catalogueFor(shop.get().verticalId()), current.get(), target)) {
      return Optional.empty();
    }
    BigDecimal amount = unusedValue(shopId, current.get(), now).add(unusedStaff(shopId, current.get(), now));
    if (amount.signum() <= 0) {
      return Optional.empty();
    }
    return Optional.of(new UpgradeCredit(amount, current.get().getCode(), current.get().getPlanName(),
        daysLeft(now, shop.get().planExpiryDate())));
  }

  /** Sum over the current plan's paid, unrefunded terms that have not ended yet. */
  BigDecimal unusedValue(String shopId, Plan current, Instant now) {
    List<PlanTransaction> terms = planTransactionRepository.findByShopId(shopId, Sort.by("createdAt"));
    BigDecimal total = BigDecimal.ZERO;
    for (PlanTransaction tx : terms) {
      if (tx.getRefundedAt() != null || tx.getTermStartsAt() == null || tx.getTermEndsAt() == null
          || !tx.getTermEndsAt().isAfter(now) || !samePlan(tx, current)) {
        continue;
      }
      total = total.add(unused(paidForPlan(tx), tx.getTermStartsAt(), tx.getTermEndsAt(), now));
    }
    return total.setScale(2, RoundingMode.HALF_UP);
  }

  /** Sum over the current HR plan's paid extra staff; zero on every other plan. */
  private BigDecimal unusedStaff(String shopId, Plan current, Instant now) {
    if (!PlanScope.isHr(current.getVerticalId())) {
      return BigDecimal.ZERO;
    }
    return shopAddOnRepository.findByShopId(shopId).stream()
        .filter(addOn -> addOn.getGrantType() == AddOnGrantType.STAFF && addOn.getRevokedAt() == null
            && Objects.equals(addOn.getPlanCode(), current.getCode())
            && addOn.getAmountPaid() != null && addOn.getAmountPaid().signum() > 0)
        .map(staff -> unused(staff.getAmountPaid(), staff.getStartsAt(), staff.getPaidUntil(), now))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** {@code paid} × the share of [start, end) still ahead of {@code now}. */
  static BigDecimal unused(BigDecimal paid, Instant start, Instant end, Instant now) {
    long term = Duration.between(start, end).getSeconds();
    if (paid == null || paid.signum() <= 0 || term <= 0) {
      return BigDecimal.ZERO;
    }
    long left = Duration.between(now.isAfter(start) ? now : start, end).getSeconds();
    if (left <= 0) {
      return BigDecimal.ZERO;
    }
    return paid.multiply(BigDecimal.valueOf(left)).divide(BigDecimal.valueOf(term), 2, RoundingMode.HALF_UP);
  }

  /** The PLAN line after vouchers (wallet credit counts as paid); the whole amount for older rows. */
  static BigDecimal paidForPlan(PlanTransaction tx) {
    if (tx.getItems() != null) {
      for (OrderLine line : tx.getItems()) {
        if (PricingConstants.ITEM_TYPE_PLAN.equals(line.getType()) && line.getLineTotal() != null) {
          return line.getLineTotal();
        }
      }
    }
    return tx.getAmount() != null ? tx.getAmount() : BigDecimal.ZERO;
  }

  private static boolean samePlan(PlanTransaction tx, Plan current) {
    return current.getId().equals(tx.getPlanId())
        || (current.getCode() != null && current.getCode().equals(tx.getPlanCode()));
  }

  static long daysLeft(Instant now, Instant expiry) {
    long seconds = Duration.between(now, expiry).getSeconds();
    return seconds <= 0 ? 0 : (seconds + DAY.getSeconds() - 1) / DAY.getSeconds();
  }
}
