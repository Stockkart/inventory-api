package com.inventory.plan.service;

import com.inventory.plan.api.port.ShopPort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.entitlement.PlanFeature;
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
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EntitlementServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-27T00:00:00Z");

  @Mock
  private ShopSubscriptionRepository shopSubscriptionRepository;

  @Mock
  private ShopPort shopProvider;

  @Mock
  private PlanRepository planRepository;

  @Mock
  private EffectivePlanResolver effectivePlanResolver;

  @Mock
  private ShopAddOnRepository shopAddOnRepository;

  @InjectMocks
  private EntitlementService service;

  @BeforeEach
  void fixClock() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void activeSubscriptionGetsItsPlanFeaturesAndLimits() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("pro")).thenReturn(Optional.of(
        plan("pro", "PROFESSIONAL", Set.of(PlanFeature.ACCOUNTING), 5, 1000)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.source()).isEqualTo(EntitlementSource.PLAN);
    assertThat(result.planCode()).isEqualTo("PROFESSIONAL");
    assertThat(result.allows(PlanFeature.ACCOUNTING)).isTrue();
    assertThat(result.allows(PlanFeature.SALARY)).isFalse();
    assertThat(result.userLimit()).isEqualTo(5);
    assertThat(result.ocrLimit()).isEqualTo(1000);
  }

  @Test
  void theAccountingAddOnAlsoUnlocksCustomerCredit() {
    subscription("starter", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("starter")).thenReturn(Optional.of(
        plan("starter", "STARTER", Set.of(), 2, 100)));
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        addOn("ACCOUNTING", AddOnGrantType.FEATURE, PlanFeature.ACCOUNTING, 1, NOW.plusSeconds(60))));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.allows(PlanFeature.ACCOUNTING)).isTrue();
    assertThat(result.allows(PlanFeature.CREDIT_BALANCE)).isTrue();
    assertThat(result.effectiveFeatures()).contains(PlanFeature.CREDIT_BALANCE);
    assertThat(result.allows(PlanFeature.SALARY)).isFalse();
  }

  @Test
  void aPlanWithAccountingAlsoGetsCustomerCreditEvenIfItDoesNotListIt() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("pro")).thenReturn(Optional.of(
        plan("pro", "PROFESSIONAL", Set.of(PlanFeature.ACCOUNTING), 5, 1000)));

    assertThat(service.resolve("shop-1").allows(PlanFeature.CREDIT_BALANCE)).isTrue();
  }

  @Test
  void withoutAccountingThereIsNoCustomerCredit() {
    subscription("starter", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("starter")).thenReturn(Optional.of(
        plan("starter", "STARTER", Set.of(PlanFeature.BARCODE_GENERATOR), 2, 100)));
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        addOn("SALARY_MODULE", AddOnGrantType.FEATURE, PlanFeature.SALARY, 1, NOW.plusSeconds(60))));

    assertThat(service.resolve("shop-1").allows(PlanFeature.CREDIT_BALANCE)).isFalse();
  }

  @Test
  void aSnapshotOfTheGrantedTermWinsOverTheLiveCatalogue() {
    when(shopSubscriptionRepository.findById("shop-1")).thenReturn(Optional.of(ShopSubscription.builder()
        .id("shop-1").shopId("shop-1").planId("pro").status(SubscriptionStatus.ACTIVE)
        .expiresAt(NOW.plusSeconds(3600))
        .terms(PlanTermsSnapshot.builder()
            .planId("pro").planCode("PROFESSIONAL").features(Set.of(PlanFeature.ACCOUNTING))
            .userLimit(5).ocrLimit(1000).build())
        .build()));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.allows(PlanFeature.ACCOUNTING)).isTrue();
    assertThat(result.userLimit()).isEqualTo(5);
    assertThat(result.ocrLimit()).isEqualTo(1000);
    Mockito.verifyNoInteractions(planRepository);
  }

  @Test
  void expiredSubscriptionFallsBackToTrialSetNotEmpty() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.minusSeconds(1));
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.of(
        plan("starter", "STARTER", Set.of(PlanFeature.BARCODE_GENERATOR), 1, 50)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.source()).isEqualTo(EntitlementSource.TRIAL);
    assertThat(result.features()).containsExactly(PlanFeature.BARCODE_GENERATOR);
  }

  @Test
  void legacyPlanWithoutCodeIsGrandfatheredWithEveryFeatureAndNoLimits() {
    subscription("silver", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("silver")).thenReturn(Optional.of(plan("silver", null, Set.of(), 2, null)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.source()).isEqualTo(EntitlementSource.LEGACY_GRANDFATHERED);
    assertThat(result.effectiveFeatures()).containsExactlyInAnyOrder(PlanFeature.values());
    assertThat(result.userLimit()).isNull();
  }

  @Test
  void unlimitedPlanHasNoLimits() {
    subscription("ent", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    Plan enterprise = plan("ent", "ENTERPRISE", Set.of(), 10, 100);
    enterprise.setUnlimited(true);
    when(planRepository.findById("ent")).thenReturn(Optional.of(enterprise));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.userLimit()).isNull();
    assertThat(result.ocrLimit()).isNull();
  }

  @Test
  void missingSubscriptionReadsShopPlanFields() {
    when(shopSubscriptionRepository.findById("shop-1")).thenReturn(Optional.empty());
    when(shopProvider.getShop("shop-1")).thenReturn(Optional.of(new ShopInfo("shop-1", "pro", NOW.plusSeconds(60))));
    when(planRepository.findById("pro")).thenReturn(Optional.of(plan("pro", "PROFESSIONAL", Set.of(), 5, 10)));

    assertThat(service.resolve("shop-1").source()).isEqualTo(EntitlementSource.PLAN);
  }

  @Test
  void noTrialPlanYieldsEmptyTrialSetInsteadOfThrowing() {
    subscription(null, SubscriptionStatus.TRIAL, NOW.plusSeconds(60));
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.empty());

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.source()).isEqualTo(EntitlementSource.TRIAL);
    assertThat(result.features()).containsExactlyInAnyOrder(PlanFeature.values());
  }

  @Test
  void runningTrialGetsEveryFeatureButKeepsTrialLimits() {
    subscription(null, SubscriptionStatus.TRIAL, NOW.plusSeconds(3600));
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.of(
        plan("trial", "TRIAL", Set.of(PlanFeature.BARCODE_GENERATOR), 2, 20)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.source()).isEqualTo(EntitlementSource.TRIAL);
    assertThat(result.features()).containsExactlyInAnyOrder(PlanFeature.values());
    assertThat(result.userLimit()).isEqualTo(2);
    assertThat(result.ocrLimit()).isEqualTo(20);
  }

  @Test
  void endedTrialGetsOnlyTheTrialPlanSet() {
    subscription(null, SubscriptionStatus.TRIAL, NOW.minusSeconds(1));
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.of(
        plan("trial", "TRIAL", Set.of(PlanFeature.BARCODE_GENERATOR), 2, 20)));

    assertThat(service.resolve("shop-1").features()).containsExactly(PlanFeature.BARCODE_GENERATOR);
  }

  @Test
  void liveAddOnsAddFeaturesAndSeatsButExpiredOnesAndCreditsDoNot() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("pro")).thenReturn(Optional.of(
        plan("pro", "PROFESSIONAL", Set.of(PlanFeature.ACCOUNTING), 3, 500)));
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        addOn("MARKETING_MODULE", AddOnGrantType.FEATURE, PlanFeature.MARKETING, 1, NOW.plusSeconds(60)),
        addOn("ADDITIONAL_USER", AddOnGrantType.SEATS, null, 2, NOW.plusSeconds(60)),
        addOn("SALARY_MODULE", AddOnGrantType.FEATURE, PlanFeature.SALARY, 1, NOW.minusSeconds(1)),
        addOn("OCR_TOPUP_500", AddOnGrantType.OCR_CREDITS, null, 500, null)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.features()).containsExactlyInAnyOrder(
        PlanFeature.ACCOUNTING, PlanFeature.CREDIT_BALANCE, PlanFeature.MARKETING);
    assertThat(result.userLimit()).isEqualTo(5);
    assertThat(result.ocrLimit()).isEqualTo(500);
    assertThat(result.addOnCodes()).containsExactlyInAnyOrder("MARKETING_MODULE", "ADDITIONAL_USER");
  }

  @Test
  void cachesUntilTtlOrInvalidation() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    when(planRepository.findById("pro")).thenReturn(Optional.of(plan("pro", "PROFESSIONAL", Set.of(), 5, 10)));

    service.resolve("shop-1");
    service.resolve("shop-1");
    verify(shopSubscriptionRepository, times(1)).findById("shop-1");

    service.invalidate("shop-1");
    service.resolve("shop-1");
    verify(shopSubscriptionRepository, times(2)).findById("shop-1");

    service.clock = Clock.fixed(NOW.plusSeconds(service.cacheTtlSeconds), ZoneOffset.UTC);
    service.resolve("shop-1");
    verify(shopSubscriptionRepository, times(3)).findById("shop-1");
  }

  @Test
  void paidTermIsTheLiveDatedPaidSubscription() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));

    assertThat(service.paidTerm("shop-1")).contains(new PaidTerm("pro", NOW.plusSeconds(3600)));
  }

  @Test
  void noPaidTermOnTrialAfterExpiryOrWithoutAnEndDate() {
    subscription(null, SubscriptionStatus.TRIAL, NOW.plusSeconds(3600));
    assertThat(service.paidTerm("shop-1")).isEmpty();

    subscription("pro", SubscriptionStatus.EXPIRED, NOW.minusSeconds(1));
    assertThat(service.paidTerm("shop-1")).isEmpty();

    subscription("pro", SubscriptionStatus.ACTIVE, NOW.minusSeconds(1));
    assertThat(service.paidTerm("shop-1")).isEmpty();

    subscription("pro", SubscriptionStatus.ACTIVE, null);
    assertThat(service.paidTerm("shop-1")).isEmpty();

    assertThat(service.paidTerm(null)).isEmpty();
  }

  @Test
  void staffAllowanceIsThePlanPlusLiveStaffAddOns() {
    hrShopOnAttendancePlan(3);
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        staff("HR_ATTENDANCE", 5, null, NOW.plusSeconds(60)),
        staff("HR_ATTENDANCE", 7, null, NOW.minusSeconds(1))));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.verticalId()).isEqualTo("hr");
    assertThat(result.staffLimit()).isEqualTo(8);
    verify(shopProvider, times(1)).getShop("shop-1");
    service.resolve("shop-1");
    verify(shopProvider, times(1)).getShop("shop-1");
  }

  @Test
  void staffAddOnsOfAnotherPlanDoNotCount() {
    hrShopOnAttendancePlan(3);
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        staff("HR_SALARY", 5, null, NOW.plusSeconds(60))));

    assertThat(service.resolve("shop-1").staffLimit()).isEqualTo(3);
  }

  @Test
  void staffAddOnsDoNotCountBeforeTheyStart() {
    hrShopOnAttendancePlan(3);
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        staff("HR_ATTENDANCE", 5, NOW.plusSeconds(1), NOW.plusSeconds(60)),
        staff("HR_ATTENDANCE", 2, NOW, NOW.plusSeconds(60))));

    assertThat(service.resolve("shop-1").staffLimit()).isEqualTo(5);
  }

  @Test
  void aPlanWithoutAStaffLimitStaysUnlimitedWhateverAddOnsExist() {
    hrShopOnAttendancePlan(null);
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(
        staff("HR_ATTENDANCE", 5, null, NOW.plusSeconds(60))));

    assertThat(service.resolve("shop-1").staffLimit()).isNull();
  }

  @Test
  void unlimitedBillingKeepsTheHrStaffLimit() {
    hrShop();
    subscription("att", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    Plan attendance = plan("att", "HR_ATTENDANCE", Set.of(), 5, 10);
    attendance.setStaffLimit(3);
    attendance.setUnlimited(true);
    when(planRepository.findById("att")).thenReturn(Optional.of(attendance));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.staffLimit()).isEqualTo(3);
    assertThat(result.userLimit()).isNull();
    assertThat(result.ocrLimit()).isNull();
  }

  @Test
  void aPaidTermWithUnlimitedBillingKeepsItsStaffLimit() {
    hrShop();
    when(shopSubscriptionRepository.findById("shop-1")).thenReturn(Optional.of(ShopSubscription.builder()
        .id("shop-1").shopId("shop-1").planId("att").status(SubscriptionStatus.ACTIVE)
        .expiresAt(NOW.plusSeconds(3600))
        .terms(PlanTermsSnapshot.builder()
            .planId("att").planCode("HR_ATTENDANCE").features(Set.of()).unlimited(true).staffLimit(3).build())
        .build()));

    assertThat(service.resolve("shop-1").staffLimit()).isEqualTo(3);
  }

  @Test
  void otherShopsHaveNoStaffLimit() {
    subscription("pro", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    Plan pro = plan("pro", "PROFESSIONAL", Set.of(), 5, 10);
    pro.setStaffLimit(3);
    when(planRepository.findById("pro")).thenReturn(Optional.of(pro));

    assertThat(service.resolve("shop-1").staffLimit()).isNull();
  }

  @Test
  void aRunningHrTrialHasEveryFeatureAndNoStaffOrLoginLimit() {
    hrShop();
    subscription(null, SubscriptionStatus.TRIAL, NOW.plusSeconds(3600));
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.of(
        plan("trial", "TRIAL", Set.of(PlanFeature.BARCODE_GENERATOR), 2, 20)));

    ShopEntitlements result = service.resolve("shop-1");

    assertThat(result.features()).containsExactlyInAnyOrder(PlanFeature.values());
    assertThat(result.userLimit()).isNull();
    assertThat(result.staffLimit()).isNull();
  }

  @Test
  void anEndedHrTrialOrPlanHasNoStaffLimit() {
    hrShop();
    when(effectivePlanResolver.findTrialPlan()).thenReturn(Optional.of(plan("trial", "TRIAL", Set.of(), 2, 20)));

    subscription(null, SubscriptionStatus.TRIAL, NOW.minusSeconds(1));
    assertThat(service.resolve("shop-1").staffLimit()).isNull();

    service.invalidate("shop-1");
    subscription("att", SubscriptionStatus.ACTIVE, NOW.minusSeconds(1));
    assertThat(service.resolve("shop-1").staffLimit()).isNull();
  }

  @Test
  void thePaidTermKeepsItsStaffLimitWhenThePlanChanges() {
    hrShop();
    when(shopSubscriptionRepository.findById("shop-1")).thenReturn(Optional.of(ShopSubscription.builder()
        .id("shop-1").shopId("shop-1").planId("att").status(SubscriptionStatus.ACTIVE)
        .expiresAt(NOW.plusSeconds(3600))
        .terms(PlanTermsSnapshot.builder()
            .planId("att").planCode("HR_ATTENDANCE").features(Set.of()).staffLimit(3).build())
        .build()));

    assertThat(service.resolve("shop-1").staffLimit()).isEqualTo(3);
    Mockito.verifyNoInteractions(planRepository);
  }

  private void hrShop() {
    when(shopProvider.getShop("shop-1"))
        .thenReturn(Optional.of(new ShopInfo("shop-1", null, null, "hr")));
  }

  private void hrShopOnAttendancePlan(Integer staffLimit) {
    hrShop();
    subscription("att", SubscriptionStatus.ACTIVE, NOW.plusSeconds(3600));
    Plan attendance = plan("att", "HR_ATTENDANCE", Set.of(), null, null);
    attendance.setStaffLimit(staffLimit);
    when(planRepository.findById("att")).thenReturn(Optional.of(attendance));
  }

  private static ShopAddOn staff(String planCode, int granted, Instant startsAt, Instant expiresAt) {
    return ShopAddOn.builder().shopId("shop-1").addOnCode("STAFF_" + planCode).grantType(AddOnGrantType.STAFF)
        .planCode(planCode).quantity(granted).grantedQuantity(granted).startsAt(startsAt).expiresAt(expiresAt)
        .build();
  }

  private static ShopAddOn addOn(String code, AddOnGrantType type, PlanFeature feature, int granted, Instant expiresAt) {
    return ShopAddOn.builder().shopId("shop-1").addOnCode(code).grantType(type).grantsFeature(feature)
        .quantity(1).grantedQuantity(granted).expiresAt(expiresAt).build();
  }

  private void subscription(String planId, SubscriptionStatus status, Instant expiresAt) {
    when(shopSubscriptionRepository.findById("shop-1")).thenReturn(Optional.of(ShopSubscription.builder()
        .id("shop-1").shopId("shop-1").planId(planId).status(status).expiresAt(expiresAt).build()));
  }

  static Plan plan(String id, String code, Set<PlanFeature> features, Integer userLimit, Integer ocrLimit) {
    Plan plan = new Plan();
    plan.setId(id);
    plan.setCode(code);
    plan.setFeatures(features);
    plan.setUserLimit(userLimit);
    plan.setOcrLimit(ocrLimit);
    return plan;
  }
}
