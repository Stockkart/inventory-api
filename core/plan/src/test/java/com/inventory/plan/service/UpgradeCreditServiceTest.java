package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.UpgradeCredit;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.utils.constants.PricingConstants;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

/** Credit for the unused days of the current paid plan on an upgrade (owner decision 2026-11-29). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UpgradeCreditServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

  @Mock private ShopPort shopProvider;
  @Mock private PlanRepository planRepository;
  @Mock private PlanTransactionRepository planTransactionRepository;
  @Mock private EffectivePlanResolver effectivePlanResolver;
  @Mock private ShopAddOnRepository shopAddOnRepository;
  @InjectMocks private UpgradeCreditService service;

  private final Plan professional = plan("pro", "PROFESSIONAL", "Professional");
  private final Plan enterprise = plan("ent", "ENTERPRISE", "Enterprise");

  @BeforeEach
  void setUp() {
    when(effectivePlanResolver.catalogueFor(null)).thenReturn(List.of(professional, enterprise));
    when(planRepository.findById("pro")).thenReturn(Optional.of(professional));
    when(planRepository.findById("ent")).thenReturn(Optional.of(enterprise));
  }

  /** The owner's example: ₹9,999 paid for 365 days, 200 left, so ₹5,478.90 off. */
  @Test
  void creditsTheUnusedShareOfWhatWasPaid() {
    Instant start = NOW.minus(165, ChronoUnit.DAYS);
    Instant end = NOW.plus(200, ChronoUnit.DAYS);
    shopOn("pro", end);
    terms(term("pro", "9999.00", start, end, null));

    UpgradeCredit credit = service.creditFor("shop-1", enterprise, NOW).orElseThrow();

    assertThat(credit.amount()).isEqualByComparingTo("5478.90");
    assertThat(credit.daysLeft()).isEqualTo(200);
    assertThat(credit.fromPlanName()).isEqualTo("Professional");
  }

  /** A voucher-priced term credits the price after the voucher, not the list price. */
  @Test
  void usesThePlanLineAfterVouchersAndIgnoresAddOns() {
    Instant end = NOW.plus(100, ChronoUnit.DAYS);
    PlanTransaction tx = term("pro", "12000.00", NOW.minus(100, ChronoUnit.DAYS), end, null);
    tx.setItems(List.of(
        OrderLine.builder().type(PricingConstants.ITEM_TYPE_PLAN).lineTotal(new BigDecimal("8000.00")).build(),
        OrderLine.builder().type(PricingConstants.ITEM_TYPE_ADDON).lineTotal(new BigDecimal("4000.00")).build()));
    shopOn("pro", end);
    terms(tx);

    assertThat(service.creditFor("shop-1", enterprise, NOW).orElseThrow().amount()).isEqualByComparingTo("4000.00");
  }

  /** An early renewal not started yet counts in full; refunded and admin (₹0) terms give nothing. */
  @Test
  void countsAFutureRenewalInFullAndSkipsRefundedAndFreeTerms() {
    Instant firstEnd = NOW.plus(100, ChronoUnit.DAYS);
    Instant renewalEnd = firstEnd.plus(365, ChronoUnit.DAYS);
    shopOn("pro", renewalEnd);
    terms(
        term("pro", "3650.00", NOW.minus(265, ChronoUnit.DAYS), firstEnd, null),
        term("pro", "9999.00", firstEnd, renewalEnd, null),
        term("pro", "5000.00", NOW.minus(10, ChronoUnit.DAYS), firstEnd, NOW.minus(1, ChronoUnit.DAYS)),
        term("pro", "0", NOW.minus(10, ChronoUnit.DAYS), firstEnd, null));

    assertThat(service.creditFor("shop-1", enterprise, NOW).orElseThrow().amount()).isEqualByComparingTo("10999.00");
  }

  @Test
  void noCreditForALowerPlanOrAShopWithoutPaidDaysOrRecords() {
    shopOn("ent", NOW.plus(30, ChronoUnit.DAYS));
    terms(term("ent", "13999.00", NOW.minus(335, ChronoUnit.DAYS), NOW.plus(30, ChronoUnit.DAYS), null));
    assertThat(service.creditFor("shop-1", professional, NOW)).isEmpty();

    shopOn("pro", NOW.minus(1, ChronoUnit.DAYS));
    assertThat(service.creditFor("shop-1", enterprise, NOW)).isEmpty();

    shopOn("pro", NOW.plus(30, ChronoUnit.DAYS));
    terms();
    assertThat(service.creditFor("shop-1", enterprise, NOW)).isEmpty();
  }

  @Test
  void anHrShopsUpgradeIsCreditedFromTheHrCatalogue() {
    Plan attendance = plan("att", "HR_ATTENDANCE", "Attendance");
    Plan salary = plan("sal", "HR_SALARY", "Attendance + Salary");
    when(effectivePlanResolver.catalogueFor("hr")).thenReturn(List.of(attendance, salary));
    when(planRepository.findById("att")).thenReturn(Optional.of(attendance));
    Instant end = NOW.plus(100, ChronoUnit.DAYS);
    when(shopProvider.getShop("shop-1")).thenReturn(Optional.of(new ShopInfo("shop-1", "att", end, "hr")));
    terms(term("att", "2000.00", NOW.minus(100, ChronoUnit.DAYS), end, null));

    assertThat(service.creditFor("shop-1", salary, NOW).orElseThrow().amount()).isEqualByComparingTo("1000.00");
  }

  private void shopOn(String planId, Instant expiry) {
    when(shopProvider.getShop("shop-1")).thenReturn(Optional.of(new ShopInfo("shop-1", planId, expiry)));
  }

  private void terms(PlanTransaction... txs) {
    when(planTransactionRepository.findByShopId(any(), any(Sort.class))).thenReturn(List.of(txs));
  }

  private static PlanTransaction term(String planId, String amount, Instant start, Instant end, Instant refundedAt) {
    PlanTransaction tx = new PlanTransaction();
    tx.setPlanId(planId);
    tx.setAmount(new BigDecimal(amount));
    tx.setTermStartsAt(start);
    tx.setTermEndsAt(end);
    tx.setRefundedAt(refundedAt);
    return tx;
  }

  private static Plan plan(String id, String code, String name) {
    Plan plan = new Plan();
    plan.setId(id);
    plan.setCode(code);
    plan.setPlanName(name);
    return plan;
  }

  @Test
  void upgradeCreditIncludesUnusedStaff() {
    Instant start = NOW.minus(100, ChronoUnit.DAYS);
    Instant end = NOW.plus(100, ChronoUnit.DAYS);
    Plan salary = onAttendance(end, term("att", "2000.00", start, end, null));
    staff(staffSet("750.00", start, end));

    assertThat(service.creditFor("shop-1", salary, NOW).orElseThrow().amount()).isEqualByComparingTo("1375.00");

    // a set bought with an early renewal has not started: it counts in full
    staff(staffSet("750.00", start, end), staffSet("300.00", end, end.plus(365, ChronoUnit.DAYS)));
    assertThat(service.creditFor("shop-1", salary, NOW).orElseThrow().amount()).isEqualByComparingTo("1675.00");
  }

  @Test
  void onlyPaidStaffOfTheCurrentPlanThatWereNotRefundedAreCredited() {
    Instant start = NOW.minus(100, ChronoUnit.DAYS);
    Instant end = NOW.plus(100, ChronoUnit.DAYS);
    Plan salary = onAttendance(end, term("att", "2000.00", start, end, null));
    ShopAddOn refunded = staffSet("750.00", start, end);
    refunded.setRevokedAt(NOW);
    ShopAddOn otherPlan = staffSet("750.00", start, end);
    otherPlan.setPlanCode("HR_SALARY");
    ShopAddOn granted = staffSet("0", null, null);
    ShopAddOn unrecorded = staffSet("0", null, null);
    unrecorded.setAmountPaid(null);
    staff(refunded, otherPlan, granted, unrecorded);

    assertThat(service.creditFor("shop-1", salary, NOW).orElseThrow().amount()).isEqualByComparingTo("1000.00");
  }

  /** Bought with 6 granted months left, upgraded half way through them. */
  @Test
  void staffBoughtOnGrantedMonthsArePaidUntilThePlanEnds() {
    Instant bought = NOW.minus(90, ChronoUnit.DAYS);
    Instant planEnd = NOW.plus(90, ChronoUnit.DAYS);
    PlanTransaction granted = term("att", "0", bought, planEnd, null);
    granted.setPlanCode("HR_ATTENDANCE");
    Plan salary = onAttendance(planEnd, granted);
    StaffCoverage coverage = new StaffCoverage();
    ReflectionTestUtils.setField(coverage, "planTransactionRepository", planTransactionRepository);
    Instant paidUntil = coverage.paidUntil("shop-1", "HR_ATTENDANCE", planEnd, bought);
    assertThat(paidUntil).isEqualTo(planEnd);
    staff(staffSet("150.00", bought, paidUntil));

    assertThat(service.creditFor("shop-1", salary, NOW).orElseThrow().amount()).isEqualByComparingTo("75.00");
  }

  @Test
  void normalPlansKeepTodaysCredit() {
    Instant end = NOW.plus(100, ChronoUnit.DAYS);
    shopOn("pro", end);
    terms(term("pro", "9999.00", NOW.minus(100, ChronoUnit.DAYS), end, null));

    assertThat(service.creditFor("shop-1", enterprise, NOW).orElseThrow().amount()).isEqualByComparingTo("4999.50");
    verifyNoInteractions(shopAddOnRepository);
  }

  /** Puts the shop on HR Attendance; returns the plan above it. */
  private Plan onAttendance(Instant end, PlanTransaction... txs) {
    Plan attendance = plan("att", "HR_ATTENDANCE", "Attendance");
    attendance.setVerticalId("hr");
    Plan salary = plan("sal", "HR_SALARY", "Attendance + Salary");
    when(effectivePlanResolver.catalogueFor("hr")).thenReturn(List.of(attendance, salary));
    when(planRepository.findById("att")).thenReturn(Optional.of(attendance));
    when(shopProvider.getShop("shop-1")).thenReturn(Optional.of(new ShopInfo("shop-1", "att", end, "hr")));
    terms(txs);
    return salary;
  }

  private void staff(ShopAddOn... addOns) {
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(addOns));
  }

  private static ShopAddOn staffSet(String paid, Instant startsAt, Instant paidUntil) {
    return ShopAddOn.builder().shopId("shop-1").grantType(AddOnGrantType.STAFF).planCode("HR_ATTENDANCE")
        .amountPaid(new BigDecimal(paid)).startsAt(startsAt).paidUntil(paidUntil).expiresAt(paidUntil).build();
  }
}
