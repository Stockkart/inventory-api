package com.inventory.plan.service.audit;

import com.inventory.plan.api.port.ShopPort.AdminShop;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopCredit;
import com.inventory.plan.domain.model.ShopSubscription;
import com.inventory.plan.rest.dto.response.AuditAddOnRow;
import com.inventory.plan.rest.dto.response.AuditShopRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds audit shop rows from already-read data; no reads happen here. */
final class ShopAuditRows {

  /** Shown as the shop state when the shop is deactivated, whatever its stored status. */
  static final String DEACTIVATED = "DEACTIVATED";

  private ShopAuditRows() {}

  /** Everything read for the shops in scope, grouped by shop id. */
  record Data(Map<String, ShopSubscription> subscriptions, Map<String, List<ShopAddOn>> addOns,
      Map<String, List<PlanPaymentOrder>> orders, Map<String, List<PlanTransaction>> orderless,
      Map<String, ShopCredit> wallets, Map<String, Plan> plans) {}

  static AuditShopRow build(AdminShop shop, Data data, Instant now) {
    String shopId = shop.shopId();
    ShopSubscription sub = data.subscriptions().get(shopId);
    Instant expiresAt = sub != null ? sub.getExpiresAt() : shop.planExpiryDate();
    AuditRules.Lifetime lifetime = AuditRules.lifetime(data.orders().getOrDefault(shopId, List.of()),
        data.orderless().getOrDefault(shopId, List.of()));
    boolean hasPaid = lifetime.total().signum() > 0;
    String planId = sub != null ? sub.getPlanId() : shop.planId();
    Plan plan = planId == null ? null : data.plans().get(planId);
    ShopCredit wallet = data.wallets().get(shopId);
    BigDecimal walletAvailable = wallet != null && wallet.getAvailableBalance() != null
        ? wallet.getAvailableBalance() : BigDecimal.ZERO;
    return AuditShopRow.builder()
        .shopId(shopId)
        .shopName(shop.name())
        .verticalId(shop.verticalId())
        .shopState(shop.active() ? shop.state() : DEACTIVATED)
        .shopPhone(shop.contactPhone())
        .shopEmail(shop.contactEmail())
        .status(AuditRules.displayStatus(sub != null ? sub.getStatus() : null, expiresAt, now, hasPaid))
        .planCode(plan != null ? plan.getCode() : null)
        .planName(plan != null ? plan.getPlanName() : null)
        .expiresAt(expiresAt)
        .expiryMismatch(AuditRules.expiryMismatch(sub != null,
            sub != null ? sub.getExpiresAt() : null, shop.planExpiryDate()))
        .daysLeft(AuditRules.daysLeft(expiresAt, now))
        .lastPaidAt(lifetime.lastPaidAt())
        .lastPaidAmount(lifetime.lastPaidAmount())
        .lifetimePaid(lifetime.total())
        .lifetimePaidCash(lifetime.cash())
        .lifetimePaidWallet(lifetime.wallet())
        .walletAvailable(walletAvailable)
        .activeAddOns(activeAddOns(data.addOns().getOrDefault(shopId, List.of()), now))
        .build();
  }

  /** Not revoked and not expired, soonest expiry first, add-ons that never expire last. */
  static List<AuditAddOnRow> activeAddOns(List<ShopAddOn> addOns, Instant now) {
    return addOns.stream()
        .filter(a -> a.getRevokedAt() == null && a.isLive(now))
        .sorted(Comparator.comparing(ShopAddOn::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(a -> Objects.toString(a.getAddOnCode(), "")))
        .map(a -> addOnRow(a, now))
        .toList();
  }

  static AuditAddOnRow addOnRow(ShopAddOn a, Instant now) {
    return AuditAddOnRow.builder()
        .code(a.getAddOnCode())
        .name(a.getName())
        .quantity(a.getQuantity())
        .grantedQuantity(a.getGrantedQuantity())
        .remainingCredits(a.getRemainingCredits())
        .startsAt(a.getStartsAt())
        .expiresAt(a.getExpiresAt())
        .daysLeft(AuditRules.daysLeft(a.getExpiresAt(), now))
        .source(a.getSource())
        .build();
  }

  private static final Set<ShopDisplayStatus> EXPIRING_STATUSES =
      Set.of(ShopDisplayStatus.TRIAL, ShopDisplayStatus.ACTIVE);

  /** Trial or active, and expiring today or within {@code days} IST calendar days. */
  static boolean expiringWithin(AuditShopRow row, int days) {
    return EXPIRING_STATUSES.contains(row.getStatus()) && row.getDaysLeft() != null
        && row.getDaysLeft() >= 0 && row.getDaysLeft() <= days;
  }
}
