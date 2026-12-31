package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.EntitlementEnforcementMode;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.domain.model.Usage;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EntitlementGuardTest {

  @Mock
  private EntitlementService entitlementService;

  @Mock
  private UsageService usageService;

  @Mock
  private EffectivePlanResolver effectivePlanResolver;

  @Mock
  private ShopAddOnService shopAddOnService;

  @Mock
  private StaffCountPort staffCount;

  @InjectMocks
  private EntitlementGuard guard;

  @Test
  void enforceBlocksMissingFeatureWithUpsellDetails() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, null));
    Plan pro = EntitlementServiceTest.plan("pro", "PROFESSIONAL", Set.of(PlanFeature.ACCOUNTING), 5, 10);
    when(effectivePlanResolver.catalogueFor(null)).thenReturn(List.of(pro));

    assertThatThrownBy(() -> guard.requireFeature("shop-1", PlanFeature.ACCOUNTING))
        .isInstanceOfSatisfying(EntitlementException.class, e -> {
          assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_IN_PLAN);
          assertThat(e.getDetails())
              .containsEntry("feature", "ACCOUNTING")
              .containsEntry("requiredPlanCode", "PROFESSIONAL")
              .containsEntry("currentPlanCode", "STARTER");
        });
  }

  @Test
  void logOnlyAllowsMissingFeature() {
    guard.mode = EntitlementEnforcementMode.LOG_ONLY;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, null));

    assertThatCode(() -> guard.requireFeature("shop-1", PlanFeature.ACCOUNTING)).doesNotThrowAnyException();
    // the upgrade hint is only built for a real 402
    Mockito.verify(effectivePlanResolver, Mockito.never()).catalogueFor(Mockito.any());
  }

  @Test
  void logOnlyWritesTheSameWouldBlockLineOncePerWindow() {
    long t0 = 1_000_000L;
    assertThat(guard.shouldLog("shop-1|FEATURE_NOT_IN_PLAN|ACCOUNTING", t0)).isTrue();
    assertThat(guard.shouldLog("shop-1|FEATURE_NOT_IN_PLAN|ACCOUNTING", t0 + 1000)).isFalse();
    assertThat(guard.shouldLog("shop-2|FEATURE_NOT_IN_PLAN|ACCOUNTING", t0 + 1000)).isTrue();
    assertThat(guard.shouldLog("shop-1|FEATURE_NOT_IN_PLAN|ACCOUNTING", t0 + EntitlementGuard.LOG_EVERY_MS)).isTrue();
  }

  @Test
  void describeSaysWhetherSeatAndScanLimitsAreReached() {
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), 2, 3));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(2);
    Usage usage = new Usage();
    usage.setOcrUsed(1);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(usage);

    var response = guard.describe("shop-1");

    assertThat(response.isSeatLimitReached()).isTrue();
    assertThat(response.isOcrLimitReached()).isFalse();
  }

  @Test
  void describeWithoutLimitsReachesNone() {
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, null));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(50);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(new Usage());

    var response = guard.describe("shop-1");

    assertThat(response.isSeatLimitReached()).isFalse();
    assertThat(response.isOcrLimitReached()).isFalse();
  }

  @Test
  void offChecksNoLimitForOtherShops() {
    guard.mode = EntitlementEnforcementMode.OFF;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), 1, 1));

    guard.requireFeature("shop-1", PlanFeature.ACCOUNTING);
    guard.requireSeat("shop-1");
    guard.requireOcrUnit("shop-1");

    verifyNoInteractions(usageService, shopAddOnService, effectivePlanResolver);
  }

  @Test
  void hrShopsAreEnforcedWhenTheSwitchOnlyLogs() {
    assertHrShopsAreEnforced(EntitlementEnforcementMode.LOG_ONLY);
  }

  @Test
  void hrShopsAreEnforcedWhenTheSwitchIsOff() {
    assertHrShopsAreEnforced(EntitlementEnforcementMode.OFF);
  }

  @Test
  void otherShopsStillFollowTheSwitch() {
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), 2, null));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(2);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(new Usage());

    for (var mode : List.of(EntitlementEnforcementMode.OFF, EntitlementEnforcementMode.LOG_ONLY)) {
      guard.mode = mode;
      assertThatCode(() -> {
        guard.requireFeature("shop-1", PlanFeature.SALARY);
        guard.requireSeat("shop-1");
      }).doesNotThrowAnyException();
      assertThat(guard.describe("shop-1").getEnforcement()).isEqualTo(mode);
    }
  }

  @Test
  void describeReportsEnforceForHrShops() {
    guard.mode = EntitlementEnforcementMode.OFF;
    when(entitlementService.resolve("shop-1")).thenReturn(attendance(null, 8));
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(new Usage());

    var response = guard.describe("shop-1");

    assertThat(response.getEnforcement()).isEqualTo(EntitlementEnforcementMode.ENFORCE);
    assertThat(response.getStaffLimit()).isEqualTo(8);
  }

  @Test
  void describeCountsStaffForAnHrShop() {
    when(entitlementService.resolve("shop-1")).thenReturn(attendance(null, 8));
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(new Usage());
    when(staffCount.countedStaff("shop-1")).thenReturn(5);

    assertThat(guard.describe("shop-1").getStaffCount()).isEqualTo(5);
  }

  @Test
  void describeNeverCountsStaffForOtherShops() {
    when(entitlementService.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", "starter", "STARTER",
        EntitlementSource.PLAN, Set.of(), null, null, null, Set.of(), "medical", null));
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(new Usage());

    assertThat(guard.describe("shop-1").getStaffCount()).isNull();
    verifyNoInteractions(staffCount);
  }

  @Test
  void upgradeHintsNameAnHrPlan() {
    when(entitlementService.resolve("shop-1")).thenReturn(attendance(null, 3));
    Plan salary = EntitlementServiceTest.plan("sal", "HR_SALARY", Set.of(PlanFeature.SALARY), null, null);
    when(effectivePlanResolver.catalogueFor("hr")).thenReturn(List.of(salary));

    assertThatThrownBy(() -> guard.requireFeature("shop-1", PlanFeature.SALARY))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getDetails()).containsEntry("requiredPlanCode", "HR_SALARY"));
  }

  @Test
  void seatLimitBlocksAtLimit() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), 2, null));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(2);

    assertThatThrownBy(() -> guard.requireSeat("shop-1"))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEAT_LIMIT_REACHED));
  }

  @Test
  void seatBelowLimitPasses() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), 2, null));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(1);

    assertThatCode(() -> guard.requireSeat("shop-1")).doesNotThrowAnyException();
  }

  @Test
  void ocrQuotaBlocksWhenMonthlyIncludedIsUsed() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, 3));
    Usage usage = new Usage();
    usage.setOcrUsed(3);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(usage);

    assertThatThrownBy(() -> guard.requireOcrUnit("shop-1"))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.OCR_QUOTA_EXCEEDED));
  }

  @Test
  void purchasedScanCreditsAllowScanningPastTheMonthlyQuota() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, 3));
    Usage usage = new Usage();
    usage.setOcrUsed(3);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(usage);
    when(shopAddOnService.ocrCreditsRemaining("shop-1")).thenReturn(40);

    assertThatCode(() -> guard.requireOcrUnit("shop-1")).doesNotThrowAnyException();
  }

  @Test
  void nullLimitsAreUnlimited() {
    guard.mode = EntitlementEnforcementMode.ENFORCE;
    when(entitlementService.resolve("shop-1")).thenReturn(starter(Set.of(), null, null));

    assertThatCode(() -> {
      guard.requireSeat("shop-1");
      guard.requireOcrUnit("shop-1");
    }).doesNotThrowAnyException();
  }

  private void assertHrShopsAreEnforced(EntitlementEnforcementMode mode) {
    guard.mode = mode;
    when(entitlementService.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", "att", "HR_ATTENDANCE",
        EntitlementSource.PLAN, Set.of(), 2, 10, null, Set.of(), "hr", 3));
    when(usageService.getUserCountForShop("shop-1")).thenReturn(2);
    Usage used = new Usage();
    used.setOcrUsed(10);
    when(usageService.getOrCreateCurrentMonthUsage("shop-1")).thenReturn(used);

    assertThatThrownBy(() -> guard.requireFeature("shop-1", PlanFeature.SALARY))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_IN_PLAN));
    assertThatThrownBy(() -> guard.requireSeat("shop-1"))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEAT_LIMIT_REACHED));
    assertThatThrownBy(() -> guard.requireOcrUnit("shop-1"))
        .isInstanceOfSatisfying(EntitlementException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.OCR_QUOTA_EXCEEDED));
  }

  private static ShopEntitlements attendance(Integer userLimit, Integer staffLimit) {
    return new ShopEntitlements("shop-1", "att", "HR_ATTENDANCE", EntitlementSource.PLAN,
        Set.of(), userLimit, null, null, Set.of(), "hr", staffLimit);
  }

  private static ShopEntitlements starter(Set<PlanFeature> features, Integer userLimit, Integer ocrLimit) {
    return new ShopEntitlements("shop-1", "starter", "STARTER", EntitlementSource.TRIAL,
        features, userLimit, ocrLimit, null, Set.of(), null, null);
  }
}
