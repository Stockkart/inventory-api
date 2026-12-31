package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.DetailedException;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Carts and top-ups are covered in the OrderPricingService tests; this holds the edges. */
@ExtendWith(MockitoExtension.class)
class StaffCoverageTest {

  @Mock private StaffCountPort staffCount;
  @Mock private EntitlementService entitlementService;
  @Mock private PlanTransactionRepository planTransactionRepository;

  @InjectMocks
  private StaffCoverage coverage;

  @Test
  void aPlanWithoutAStaffLimitNeedsNoCover() {
    coverage.requireCovered("shop-1", plan(null), 0, true);

    verifyNoInteractions(staffCount, entitlementService);
  }

  @Test
  void unlimitedBillingKeepsTheStaffLimit() {
    when(staffCount.countedStaff("shop-1")).thenReturn(5);
    Plan unlimited = plan(3);
    unlimited.setUnlimited(true);

    assertThatThrownBy(() -> coverage.requireCovered("shop-1", unlimited, 1, false))
        .isInstanceOfSatisfying(DetailedException.class, e -> assertThat(e.getDetails())
            .containsEntry("extraNeeded", 2));
  }

  @Test
  void staffWithinThePlanNeedNoExtra() {
    when(staffCount.countedStaff("shop-1")).thenReturn(3, 0);

    assertThatCode(() -> {
      coverage.requireCovered("shop-1", plan(3), 0, false);
      coverage.requireCovered("shop-1", plan(3), 0, false);
    }).doesNotThrowAnyException();
  }

  @Test
  void anEarlyRenewalWithMoreStaffThanTheAllowanceCoversTheStaff() {
    when(staffCount.countedStaff("shop-1")).thenReturn(9);
    allowance(8);

    assertThatThrownBy(() -> coverage.requireCovered("shop-1", plan(3), 5, true))
        .isInstanceOfSatisfying(DetailedException.class, e -> assertThat(e.getDetails())
            .containsEntry("needed", 9).containsEntry("extraNeeded", 6));
    assertThatCode(() -> coverage.requireCovered("shop-1", plan(3), 6, true)).doesNotThrowAnyException();
  }

  @Test
  void anEarlyRenewalSaysWhyFewerStaffIsNotEnough() {
    when(staffCount.countedStaff("shop-1")).thenReturn(4);
    allowance(8);

    assertThatThrownBy(() -> coverage.requireCovered("shop-1", plan(3), 1, true))
        .hasMessage("Your plan covers 8 staff now. Add 5 extra staff to renew early, "
            + "or renew after it ends to pay for fewer.");
  }

  /** The running term has no limit but the plan now does: there is no number to keep. */
  @Test
  void anEarlyRenewalFromATermWithoutALimitCoversTheCountedStaff() {
    when(staffCount.countedStaff("shop-1")).thenReturn(4);
    allowance(null);

    assertThatCode(() -> coverage.requireCovered("shop-1", plan(3), 1, true)).doesNotThrowAnyException();
  }

  private void allowance(Integer staffLimit) {
    when(entitlementService.compute(eq("shop-1"), any())).thenReturn(new ShopEntitlements("shop-1", "att",
        "HR_ATTENDANCE", EntitlementSource.PLAN, Set.of(), null, null, null, Set.of(), "hr", staffLimit));
  }

  private static Plan plan(Integer staffLimit) {
    Plan plan = new Plan();
    plan.setCode("HR_ATTENDANCE");
    plan.setStaffLimit(staffLimit);
    return plan;
  }

  @Test
  void aShopWithNoRecordedTermPaysOneYear() {
    assertThat(coverage.paidYearsLeft("shop-1", plan(3), Instant.now())).isEqualTo(1);
  }
}
