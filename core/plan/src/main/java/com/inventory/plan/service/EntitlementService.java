package com.inventory.plan.service;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.PaidTerm;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanTermsSnapshot;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopSubscription;
import com.inventory.plan.domain.model.SubscriptionStatus;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.domain.repository.ShopSubscriptionRepository;
import com.inventory.plan.utils.PlanScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Resolves a shop's entitlements from its subscription and plan, with a short per-instance cache.
 *
 * <p>Writers that change a shop's plan call {@link #invalidate(String)}; other instances converge
 * within the TTL.
 */
@Service
@Slf4j
public class EntitlementService {

  @Autowired
  private ShopSubscriptionRepository shopSubscriptionRepository;

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private ShopAddOnRepository shopAddOnRepository;

  @Autowired
  private EffectivePlanResolver effectivePlanResolver;

  @Value("${plan.entitlements.cache-ttl-seconds:60}")
  long cacheTtlSeconds = 60;

  Clock clock = Clock.systemUTC();

  private final ConcurrentHashMap<String, CachedEntitlements> cache = new ConcurrentHashMap<>();

  public ShopEntitlements resolve(String shopId) {
    Instant now = clock.instant();
    CachedEntitlements cached = cache.get(shopId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return cached.value();
    }
    ShopEntitlements resolved = compute(shopId, now);
    cache.put(shopId, new CachedEntitlements(resolved, now.plusSeconds(cacheTtlSeconds)));
    return resolved;
  }

  public void invalidate(String shopId) {
    if (shopId != null) {
      cache.remove(shopId);
    }
  }

  public void invalidateAll() {
    cache.clear();
  }

  /**
   * The shop's paid term when it is on a paid plan that has not expired and has an end date; empty
   * on trial, after expiry, or for an undated plan (annual add-ons need a date to end on). Read
   * fresh, never from the entitlement cache, because orders are priced and fulfilled against it.
   */
  public Optional<PaidTerm> paidTerm(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    SubscriptionView subscription = currentSubscription(shopId, now, () -> shopProvider.getShop(shopId));
    if (!subscription.isPaidAndLive(now) || subscription.expiresAt() == null) {
      return Optional.empty();
    }
    return Optional.of(new PaidTerm(subscription.planId(), subscription.expiresAt()));
  }

  ShopEntitlements compute(String shopId, Instant now) {
    Optional<ShopInfo> shop = shopProvider.getShop(shopId);
    return withAddOns(fromSubscription(shopId, shop, now), now);
  }

  private ShopEntitlements fromSubscription(String shopId, Optional<ShopInfo> shop, Instant now) {
    String verticalId = shop.map(ShopInfo::verticalId).orElse(null);
    SubscriptionView subscription = currentSubscription(shopId, now, () -> shop);
    if (subscription.isPaidAndLive(now)) {
      PlanTermsSnapshot terms = subscription.terms();
      if (terms != null && subscription.planId().equals(terms.getPlanId()) && terms.getPlanCode() != null) {
        // what the shop paid for, even if the catalogue changed since
        return new ShopEntitlements(shopId, terms.getPlanId(), terms.getPlanCode(), EntitlementSource.PLAN,
            terms.getFeatures(), terms.isUnlimited() ? null : terms.getUserLimit(),
            terms.isUnlimited() ? null : terms.getOcrLimit(), subscription.expiresAt(), Set.of(),
            verticalId, staffLimit(verticalId, terms.isUnlimited(), terms.getStaffLimit()));
      }
      Optional<Plan> plan = planRepository.findById(subscription.planId());
      if (plan.isPresent()) {
        return fromPlan(shopId, plan.get(), EntitlementSource.PLAN, subscription.expiresAt(), verticalId);
      }
      log.warn("Shop {} subscribes to missing plan {}; using trial entitlements", shopId, subscription.planId());
    }
    ShopEntitlements trial = effectivePlanResolver.findTrialPlan()
        .map(plan -> fromPlan(shopId, plan, EntitlementSource.TRIAL, subscription.expiresAt(), verticalId))
        .orElseGet(() -> new ShopEntitlements(
            shopId, null, null, EntitlementSource.TRIAL, Set.of(), null, null, subscription.expiresAt(), Set.of(),
            verticalId, null));
    boolean liveTrial = subscription.status() == SubscriptionStatus.TRIAL
        && subscription.expiresAt() != null && subscription.expiresAt().isAfter(now);
    // a running free trial shows every screen; once it ends the trial plan's own set applies
    return liveTrial ? trial.withAllFeatures() : trial;
  }

  private ShopEntitlements withAddOns(ShopEntitlements base, Instant now) {
    Set<PlanFeature> features = EnumSet.noneOf(PlanFeature.class);
    Set<String> codes = new TreeSet<>();
    int seats = 0;
    int staff = 0;
    for (ShopAddOn addOn : shopAddOnRepository.findByShopId(base.shopId())) {
      if (!addOn.isLive(now) || addOn.getGrantType() == AddOnGrantType.OCR_CREDITS) {
        continue;
      }
      codes.add(addOn.getAddOnCode());
      if (addOn.getGrantType() == AddOnGrantType.FEATURE && addOn.getGrantsFeature() != null) {
        features.add(addOn.getGrantsFeature());
      } else if (addOn.getGrantType() == AddOnGrantType.SEATS) {
        seats += addOn.getGrantedQuantity();
      } else if (addOn.getGrantType() == AddOnGrantType.STAFF
          && Objects.equals(addOn.getPlanCode(), base.planCode())) {
        staff += addOn.getGrantedQuantity();
      }
    }
    return base.withAddOns(features, seats, staff, codes);
  }

  private SubscriptionView currentSubscription(String shopId, Instant now,
      Supplier<Optional<ShopInfo>> shopRecord) {
    Optional<ShopSubscription> stored = shopSubscriptionRepository.findById(shopId);
    if (stored.isPresent()) {
      ShopSubscription s = stored.get();
      return new SubscriptionView(s.getPlanId(), s.getStatus(), s.getExpiresAt(), s.getTerms());
    }
    return shopRecord.get()
        .map(shop -> new SubscriptionView(
            shop.planId(),
            ShopSubscriptionService.deriveStatus(shop.planId(), shop.planExpiryDate(), now),
            shop.planExpiryDate(), null))
        .orElseGet(() -> new SubscriptionView(null, SubscriptionStatus.TRIAL, null, null));
  }

  /** Only HR shops have a staff limit; an unlimited plan has none. */
  private static Integer staffLimit(String verticalId, boolean unlimited, Integer planStaffLimit) {
    return PlanScope.isHr(verticalId) && !unlimited ? planStaffLimit : null;
  }

  private static ShopEntitlements fromPlan(String shopId, Plan plan, EntitlementSource source, Instant expiresAt,
      String verticalId) {
    if (plan.getCode() == null) {
      return new ShopEntitlements(shopId, plan.getId(), null, EntitlementSource.LEGACY_GRANDFATHERED,
          Set.of(), null, null, expiresAt, Set.of(), verticalId, null);
    }
    boolean unlimited = plan.isUnlimited();
    return new ShopEntitlements(
        shopId,
        plan.getId(),
        plan.getCode(),
        source,
        plan.getFeatures(),
        unlimited ? null : plan.getUserLimit(),
        unlimited ? null : plan.getOcrLimit(),
        expiresAt,
        Set.of(),
        verticalId,
        staffLimit(verticalId, unlimited, plan.getStaffLimit()));
  }

  private record SubscriptionView(String planId, SubscriptionStatus status, Instant expiresAt,
      PlanTermsSnapshot terms) {
    boolean isPaidAndLive(Instant now) {
      return status == SubscriptionStatus.ACTIVE
          && StringUtils.hasText(planId)
          && (expiresAt == null || expiresAt.isAfter(now));
    }
  }

  private record CachedEntitlements(ShopEntitlements value, Instant expiresAt) {}
}
