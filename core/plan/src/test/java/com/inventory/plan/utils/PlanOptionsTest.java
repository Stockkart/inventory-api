package com.inventory.plan.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ErrorCode;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanAction;
import com.inventory.plan.rest.dto.response.PlanOptionResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanOptionsTest {

  private static final Instant NOW = Instant.parse("2026-11-21T10:00:00Z");
  private static final Plan STARTER = plan("p1", "STARTER", "2999");
  private static final Plan GROWTH = plan("p2", "GROWTH", "5999");
  private static final Plan PROFESSIONAL = plan("p3", "PROFESSIONAL", "8499");
  private static final List<Plan> CATALOGUE = List.of(STARTER, GROWTH, PROFESSIONAL);

  /** With paid days left: renew and upgrade now (owner 2026-11-29); a lower plan waits for the end. */
  @Test
  void anUpgradeIsAvailableAtOnceAndALowerPlanWaitsForThePaidPlanToEnd() {
    Instant expiry = NOW.plus(200, ChronoUnit.DAYS);

    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, GROWTH, expiry, NOW);

    assertEquals(PlanAction.BUY, options.get(0).getAction());
    assertEquals(PlanAction.CURRENT, options.get(1).getAction());
    assertEquals(PlanAction.UPGRADE, options.get(2).getAction());
    for (PlanOptionResponse open : List.of(options.get(1), options.get(2))) {
      assertTrue(open.isActionAvailable());
      assertNull(open.getUnavailableReason());
      assertNull(open.getAvailableFrom());
    }
    assertFalse(options.get(0).isActionAvailable());
    assertEquals(ErrorCode.PLAN_CHANGE_NOT_ALLOWED.getMessage(), options.get(0).getUnavailableReason());
    assertEquals(expiry, options.get(0).getAvailableFrom());
  }

  @Test
  void isUpgradeOnlyForAHigherPlan() {
    assertTrue(PlanOptions.isUpgrade(CATALOGUE, STARTER, PROFESSIONAL));
    assertFalse(PlanOptions.isUpgrade(CATALOGUE, PROFESSIONAL, STARTER));
    assertFalse(PlanOptions.isUpgrade(CATALOGUE, GROWTH, GROWTH));
  }

  @Test
  void onTheTopPlanEveryOtherPlanIsBuyNeverUpgrade() {
    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, PROFESSIONAL, NOW.plus(30, ChronoUnit.DAYS), NOW);

    assertEquals(List.of(PlanAction.BUY, PlanAction.BUY, PlanAction.CURRENT),
        options.stream().map(PlanOptionResponse::getAction).toList());
  }

  @Test
  void afterThePaidPlanEndsEveryActionIsAvailable() {
    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, GROWTH, NOW.minus(1, ChronoUnit.DAYS), NOW);

    assertEquals(List.of(PlanAction.BUY, PlanAction.CURRENT, PlanAction.UPGRADE),
        options.stream().map(PlanOptionResponse::getAction).toList());
    assertTrue(options.stream().allMatch(PlanOptionResponse::isActionAvailable));
    assertTrue(options.stream().allMatch(o -> o.getAvailableFrom() == null));
  }

  @Test
  void withoutAPaidPlanEveryPlanIsAnAvailableBuy() {
    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, null, NOW.plus(2, ChronoUnit.DAYS), NOW);

    assertTrue(options.stream().allMatch(o -> o.getAction() == PlanAction.BUY && o.isActionAvailable()));
  }

  @Test
  void aLegacyDuplicateOfACataloguePlanIsTheCurrentPlan() {
    Plan legacyGrowth = plan("old", "GROWTH", "5999");

    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, legacyGrowth, NOW.plus(5, ChronoUnit.DAYS), NOW);

    assertEquals(PlanAction.CURRENT, options.get(1).getAction());
  }

  /** Plans saved before codes existed: a shop on the old "Starter" is on Starter, not below it. */
  @Test
  void aLegacyPlanWithoutACodeIsTheCataloguePlanOfTheSameName() {
    Plan starter = named(plan("p1", "STARTER", "7999"), "Starter");
    Plan professional = named(plan("p3", "PROFESSIONAL", "9999"), "Professional");
    Plan oldStarter = named(plan("old-starter", null, "4999"), " starter ");

    List<PlanOptionResponse> options =
        PlanOptions.of(List.of(starter, professional), oldStarter, NOW.plus(20, ChronoUnit.DAYS), NOW);

    assertEquals(List.of(PlanAction.CURRENT, PlanAction.UPGRADE),
        options.stream().map(PlanOptionResponse::getAction).toList());
    assertTrue(options.get(0).isActionAvailable());
  }

  @Test
  void twoCodedPlansAreNeverMatchedByName() {
    assertFalse(PlanOptions.isSamePlan(named(plan("a", "STARTER", "1"), "Starter"),
        named(plan("b", "STARTER_OLD", "1"), "Starter")));
  }

  @Test
  void aLegacyPlanOutsideTheCatalogueIsRankedByYearlyPrice() {
    Plan legacy = plan("legacy", null, "6000");

    List<PlanOptionResponse> options = PlanOptions.of(CATALOGUE, legacy, NOW.minus(1, ChronoUnit.DAYS), NOW);

    assertEquals(List.of(PlanAction.BUY, PlanAction.BUY, PlanAction.UPGRADE),
        options.stream().map(PlanOptionResponse::getAction).toList());
  }

  private static Plan named(Plan plan, String name) {
    plan.setPlanName(name);
    return plan;
  }

  private static Plan plan(String id, String code, String arcPrice) {
    Plan plan = new Plan();
    plan.setId(id);
    plan.setCode(code);
    plan.setArcPrice(new BigDecimal(arcPrice));
    return plan;
  }

  private static final Plan HR_ATTENDANCE = plan("h1", "HR_ATTENDANCE", "1999");
  private static final Plan HR_SALARY = plan("h2", "HR_SALARY", "2999");

  @Test
  void hrAttendanceToHrSalaryIsAnUpgrade() {
    assertTrue(PlanOptions.isUpgrade(List.of(HR_ATTENDANCE, HR_SALARY), HR_ATTENDANCE, HR_SALARY));
  }

  /** Dearer than the HR plan, but not in an HR shop's catalogue. */
  @Test
  void starterIsNotAnUpgradeForAnHrShop() {
    assertFalse(PlanOptions.isUpgrade(List.of(HR_ATTENDANCE, HR_SALARY), HR_ATTENDANCE, STARTER));
  }
}
