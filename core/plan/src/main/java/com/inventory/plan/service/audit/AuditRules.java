package com.inventory.plan.service.audit;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.SubscriptionStatus;
import com.inventory.plan.utils.PlanOrderMoney;
import com.inventory.plan.utils.constants.CampaignConstants;
import com.inventory.plan.utils.constants.PlanConstants;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Pure rules shared by the admin audit pages: which payments are real money, what kind a row is,
 * and how a shop's plan state reads. Money rules come from {@link PlanOrderMoney}.
 */
public final class AuditRules {

  private static final Duration EXPIRY_TOLERANCE = Duration.ofMinutes(1);

  private AuditRules() {}

  /** Cash and wallet a customer paid in total, and the newest paid payment. */
  public record Lifetime(BigDecimal cash, BigDecimal wallet, Instant lastPaidAt, BigDecimal lastPaidAmount) {
    public BigDecimal total() {
      return cash.add(wallet);
    }
  }

  public static AuditKind kindOf(PlanPaymentOrder order) {
    if (order.isAddOnOnly()) {
      return AuditKind.ADD_ON_ONLY;
    }
    return order.getUpgradeFromPlanCode() != null ? AuditKind.UPGRADE : AuditKind.PLAN;
  }

  /** For a transaction with no payment order. */
  public static AuditKind kindOf(PlanTransaction orderless) {
    return isAdminGrant(orderless) ? AuditKind.GRANT : AuditKind.LEGACY;
  }

  /** A sold order that still holds money after refunds (cash or wallet). */
  public static boolean isPaidPayment(PlanPaymentOrder order) {
    return PlanOrderMoney.SOLD_STATUSES.contains(order.getStatus())
        && orderTotal(order).signum() > 0;
  }

  /** Order-less = blank paymentOrderId; the one definition every audit service uses. */
  public static boolean isOrderless(PlanTransaction tx) {
    return tx.getPaymentOrderId() == null || tx.getPaymentOrderId().isBlank();
  }

  /** For a transaction with no payment order: a legacy row with money that was not refunded. */
  public static boolean isPaidPayment(PlanTransaction orderless) {
    return !isAdminGrant(orderless)
        && orderless.getAmount() != null
        && orderless.getAmount().signum() > 0
        && orderless.getRefundedAt() == null;
  }

  /** Lifetime money over the paid orders and the paid order-less transactions the caller passes. */
  public static Lifetime lifetime(List<PlanPaymentOrder> orders, List<PlanTransaction> orderless) {
    BigDecimal cash = BigDecimal.ZERO;
    BigDecimal wallet = BigDecimal.ZERO;
    Instant lastAt = null;
    BigDecimal lastAmount = null;
    for (PlanPaymentOrder order : orders) {
      if (!isPaidPayment(order)) {
        continue;
      }
      cash = cash.add(PlanOrderMoney.cashAfterRefunds(order));
      wallet = wallet.add(PlanOrderMoney.walletAfterRefunds(order));
      if (isNewer(order.getPaidAt(), lastAt)) {
        lastAt = order.getPaidAt();
        lastAmount = orderTotal(order);
      }
    }
    for (PlanTransaction tx : orderless) {
      if (!isPaidPayment(tx)) {
        continue;
      }
      cash = cash.add(tx.getAmount());
      if (isNewer(tx.getCreatedAt(), lastAt)) {
        lastAt = tx.getCreatedAt();
        lastAmount = tx.getAmount();
      }
    }
    return new Lifetime(cash, wallet, lastAt, lastAmount);
  }

  /**
   * A stored TRIAL or ACTIVE whose expiry has passed is already expired; the periodic expiry job may
   * not have marked it yet.
   */
  public static ShopDisplayStatus displayStatus(SubscriptionStatus status, Instant expiresAt, Instant now,
      boolean hasPaid) {
    if (status == null) {
      return ShopDisplayStatus.NONE;
    }
    if (status == SubscriptionStatus.CANCELLED) {
      return ShopDisplayStatus.CANCELLED;
    }
    boolean lapsed = status == SubscriptionStatus.EXPIRED || (expiresAt != null && expiresAt.isBefore(now));
    if (lapsed) {
      return hasPaid ? ShopDisplayStatus.PLAN_EXPIRED : ShopDisplayStatus.TRIAL_ENDED;
    }
    return status == SubscriptionStatus.TRIAL ? ShopDisplayStatus.TRIAL : ShopDisplayStatus.ACTIVE;
  }

  /** Whole IST calendar days from now to expiry; negative when past; null when there is no expiry. */
  public static Long daysLeft(Instant expiresAt, Instant now) {
    if (expiresAt == null) {
      return null;
    }
    LocalDate from = now.atZone(CampaignConstants.CAMPAIGN_ZONE).toLocalDate();
    LocalDate to = expiresAt.atZone(CampaignConstants.CAMPAIGN_ZONE).toLocalDate();
    return ChronoUnit.DAYS.between(from, to);
  }

  /**
   * True when the subscription is missing, when only one of the two dates is set, or when they are
   * more than a minute apart. Both dates null on an existing subscription agree.
   */
  public static boolean expiryMismatch(boolean subscriptionExists, Instant subscriptionExpiry,
      Instant shopExpiry) {
    if (!subscriptionExists) {
      return true;
    }
    if (subscriptionExpiry == null || shopExpiry == null) {
      return subscriptionExpiry != shopExpiry;
    }
    return Duration.between(subscriptionExpiry, shopExpiry).abs().compareTo(EXPIRY_TOLERANCE) > 0;
  }

  private static BigDecimal orderTotal(PlanPaymentOrder order) {
    return PlanOrderMoney.cashAfterRefunds(order).add(PlanOrderMoney.walletAfterRefunds(order));
  }

  /** Granted by an admin, no money taken. */
  public static boolean isAdminGrant(PlanTransaction tx) {
    return PlanConstants.ADMIN_GRANT_PAYMENT_METHOD.equals(tx.getPaymentMethod());
  }

  private static boolean isNewer(Instant candidate, Instant current) {
    return candidate != null && (current == null || candidate.isAfter(current));
  }
}
