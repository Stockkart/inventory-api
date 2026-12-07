package com.inventory.plan.domain.model;

import com.inventory.common.entitlement.PlanFeature;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

/**
 * What a shop may use right now. A null limit means no limit.
 */
public record ShopEntitlements(
    String shopId,
    String planId,
    String planCode,
    EntitlementSource source,
    Set<PlanFeature> features,
    Integer userLimit,
    Integer ocrLimit,
    Instant expiresAt,
    Set<String> addOnCodes) {

  public ShopEntitlements {
    features = withIncludedFeatures(features);
    addOnCodes = addOnCodes == null ? Set.of() : Set.copyOf(addOnCodes);
  }

  /**
   * Accounting includes customer credit balance: whoever has Accounting, from a plan or the add-on,
   * has Credit too. There is no separate Credit add-on. Every way of building entitlements ends
   * here, so the rule holds for plans, plan snapshots and add-ons alike.
   */
  private static Set<PlanFeature> withIncludedFeatures(Set<PlanFeature> features) {
    if (features == null || features.isEmpty()) {
      return Set.of();
    }
    Set<PlanFeature> all = EnumSet.copyOf(features);
    if (all.contains(PlanFeature.ACCOUNTING)) {
      all.add(PlanFeature.CREDIT_BALANCE);
    }
    return Set.copyOf(all);
  }

  /** Plan entitlements plus live add-ons: features are the union, seats are added (§9). */
  public ShopEntitlements withAddOns(Set<PlanFeature> addOnFeatures, int extraSeats, Set<String> codes) {
    if (codes.isEmpty()) {
      return this;
    }
    Set<PlanFeature> union = EnumSet.noneOf(PlanFeature.class);
    union.addAll(features);
    union.addAll(addOnFeatures);
    return new ShopEntitlements(shopId, planId, planCode, source, union,
        userLimit == null ? null : userLimit + extraSeats, ocrLimit, expiresAt, codes);
  }

  /**
   * Every feature, limits unchanged: a running free trial shows the shop every screen. Only the
   * source decides who gets this; a trial that has ended keeps the trial plan's own set.
   */
  public ShopEntitlements withAllFeatures() {
    return new ShopEntitlements(shopId, planId, planCode, source, EnumSet.allOf(PlanFeature.class),
        userLimit, ocrLimit, expiresAt, addOnCodes);
  }

  public boolean allows(PlanFeature feature) {
    return source == EntitlementSource.LEGACY_GRANDFATHERED || features.contains(feature);
  }

  /** Features the client should treat as unlocked. */
  public Set<PlanFeature> effectiveFeatures() {
    return source == EntitlementSource.LEGACY_GRANDFATHERED ? EnumSet.allOf(PlanFeature.class) : features;
  }
}
