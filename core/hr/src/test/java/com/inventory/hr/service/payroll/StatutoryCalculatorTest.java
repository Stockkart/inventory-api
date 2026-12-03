package com.inventory.hr.service.payroll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.SalaryStructure;
import com.inventory.hr.domain.model.StatutorySettings;
import com.inventory.hr.domain.model.enums.DeductionKind;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.ProfessionalTaxState;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** PF, ESI and professional tax rules and rates (payroll statutory T2–T6). */
class StatutoryCalculatorTest {

  private static final LocalDate NOV_2026 = LocalDate.of(2026, 11, 5);
  private static final LocalDate APR_2025 = LocalDate.of(2025, 4, 30);

  private static HrSettings shop(boolean pf, boolean esi, ProfessionalTaxState pt) {
    HrSettings s = new HrSettings();
    s.setStatutory(new StatutorySettings(pf, esi, pt != null, pt));
    return s;
  }

  private static StatutoryCalculator.Context ctx(boolean pf, boolean esi, ProfessionalTaxState pt,
      LocalDate on) {
    return StatutoryCalculator.context(shop(pf, esi, pt), new Employee(), on);
  }

  private static PayrollLine.EarningItem e(EarningKind kind, String amount) {
    return new PayrollLine.EarningItem(kind, kind.name(), new BigDecimal(amount));
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), expected + " vs " + actual);
  }

  private static PayrollLine.Statutory pf(LocalDate on, PayrollLine.EarningItem... earnings) {
    List<PayrollLine.EarningItem> list = List.of(earnings);
    BigDecimal gross = list.stream().map(PayrollLine.EarningItem::getAmount)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    return StatutoryCalculator.amounts(ctx(true, false, null, on), false, PayType.MONTHLY,
        gross, list, gross).statutory();
  }

  @Test
  void pfIsTwelvePercentOfBasicWithThePensionPartSplitOut() {
    PayrollLine.Statutory s = pf(NOV_2026, e(EarningKind.BASIC, "10000"),
        e(EarningKind.HRA, "4000"), e(EarningKind.SPECIAL_ALLOWANCE, "6000"));
    assertMoney("10000", s.getPfWages());
    assertMoney("1200", s.getPfEmployee());
    // 8.33 % of 10,000 = 833 to the pension scheme, the rest of the employer's 1,200 to PF
    assertMoney("833", s.getPfEmployerPension());
    assertMoney("367", s.getPfEmployerFund());
  }

  @Test
  void pfWagesAreNeverBelowHalfOfThePayAndLeaveOutOvertimeAndBonus() {
    PayrollLine.Statutory s = pf(NOV_2026, e(EarningKind.BASIC, "6000"),
        e(EarningKind.SPECIAL_ALLOWANCE, "14000"), e(EarningKind.OVERTIME, "3000"),
        e(EarningKind.BONUS, "5000"));
    // Basic 6,000 is 30 % of 20,000: the labour codes count half, 10,000
    assertMoney("10000", s.getPfWages());
    assertMoney("1200", s.getPfEmployee());
    // without a split the whole pay is PF wages
    assertMoney("18000", pf(NOV_2026, e(EarningKind.BASE, "18000")).getPfWages());
  }

  @Test
  void pfStopsAtTheCeilingThatWasRaisedOn17September2026() {
    PayrollLine.Statutory now = pf(NOV_2026, e(EarningKind.BASIC, "30000"),
        e(EarningKind.HRA, "10000"));
    assertMoney("30000", now.getPfWages());
    assertMoney("3000", now.getPfEmployee());
    assertMoney("2083", now.getPfEmployerPension());
    assertMoney("917", now.getPfEmployerFund());

    PayrollLine.Statutory before = pf(APR_2025, e(EarningKind.BASE, "20000"));
    assertMoney("1800", before.getPfEmployee());
    assertMoney("1250", before.getPfEmployerPension());
    assertMoney("550", before.getPfEmployerFund());

    assertMoney("15000", StatutoryRates.pf(LocalDate.of(2026, 9, 16)).ceiling());
    assertMoney("25000", StatutoryRates.pf(LocalDate.of(2026, 9, 17)).ceiling());
  }

  @Test
  void esiIsRoundedUpToTheRupeeAndALowDailyWagePaysNoEmployeeShare() {
    List<PayrollLine.EarningItem> pay = List.of(e(EarningKind.BASE, "17419.35"),
        e(EarningKind.BONUS, "1000"));
    StatutoryCalculator.Amounts a = StatutoryCalculator.amounts(ctx(false, true, null, NOV_2026),
        true, PayType.MONTHLY, new BigDecimal("18000"), pay, new BigDecimal("18419.35"));
    // bonus is not ESI wages; 0.75 % of 17,419.35 = 130.65 → 131, 3.25 % = 566.13 → 567
    assertMoney("17419.35", a.statutory().getEsiWages());
    assertMoney("131", a.statutory().getEsiEmployee());
    assertMoney("567", a.statutory().getEsiEmployer());
    assertEquals(DeductionKind.ESI, a.deductions().get(0).getKind());

    StatutoryCalculator.Amounts low = StatutoryCalculator.amounts(
        ctx(false, true, null, NOV_2026), true, PayType.DAILY, new BigDecimal("170"),
        List.of(e(EarningKind.BASE, "4420")), new BigDecimal("4420"));
    assertMoney("0", low.statutory().getEsiEmployee());
    assertMoney("144", low.statutory().getEsiEmployer());
    assertTrue(low.deductions().isEmpty());

    StatutoryCalculator.Amounts notCovered = StatutoryCalculator.amounts(
        ctx(false, true, null, NOV_2026), false, PayType.MONTHLY, new BigDecimal("30000"),
        List.of(e(EarningKind.BASE, "30000")), new BigDecimal("30000"));
    assertMoney("0", notCovered.statutory().getEsiEmployer());
  }

  @Test
  void esiCoversUpToTwentyOneThousandAndHalfYearsStartInAprilAndOctober() {
    StatutoryRates.Esi rates = StatutoryRates.esi(NOV_2026);
    assertTrue(StatutoryCalculator.esiCovers(new BigDecimal("21000"), rates));
    assertFalse(StatutoryCalculator.esiCovers(new BigDecimal("21000.01"), rates));
    assertEquals(LocalDate.of(2026, 10, 1), StatutoryCalculator.halfYearStart(NOV_2026));
    assertEquals(LocalDate.of(2026, 4, 1),
        StatutoryCalculator.halfYearStart(LocalDate.of(2026, 9, 30)));
    assertEquals(LocalDate.of(2025, 10, 1),
        StatutoryCalculator.halfYearStart(LocalDate.of(2026, 3, 5)));
  }

  @Test
  void professionalTaxFollowsTheStateSlabsWithItsOwnFebruaryAmount() {
    StatutoryRates.Pt ka = StatutoryRates.pt(ProfessionalTaxState.KARNATAKA, NOV_2026);
    assertMoney("200", StatutoryRates.ptAmount(ka, new BigDecimal("25000"), false));
    assertMoney("300", StatutoryRates.ptAmount(ka, new BigDecimal("25000"), true));
    assertMoney("0", StatutoryRates.ptAmount(ka, new BigDecimal("24999.99"), false));
    // before April 2025 Karnataka charged 200 in February as well
    StatutoryRates.Pt kaOld = StatutoryRates.pt(ProfessionalTaxState.KARNATAKA,
        LocalDate.of(2025, 2, 28));
    assertMoney("200", StatutoryRates.ptAmount(kaOld, new BigDecimal("30000"), true));

    StatutoryRates.Pt mh = StatutoryRates.pt(ProfessionalTaxState.MAHARASHTRA, NOV_2026);
    assertMoney("0", StatutoryRates.ptAmount(mh, new BigDecimal("7500"), false));
    assertMoney("175", StatutoryRates.ptAmount(mh, new BigDecimal("9000"), false));
    assertMoney("200", StatutoryRates.ptAmount(mh, new BigDecimal("12000"), false));
    assertMoney("300", StatutoryRates.ptAmount(mh, new BigDecimal("12000"), true));

    StatutoryCalculator.Context feb = ctx(false, false, ProfessionalTaxState.KARNATAKA,
        LocalDate.of(2027, 2, 5));
    StatutoryCalculator.Amounts a = StatutoryCalculator.amounts(feb, false, PayType.MONTHLY,
        new BigDecimal("30000"), List.of(e(EarningKind.BASE, "30000")), new BigDecimal("30000"));
    assertMoney("300", a.statutory().getProfessionalTax());
    assertEquals("Professional tax", a.deductions().get(0).getLabel());
  }

  @Test
  void aPersonCanOptOutAndNothingIsWorkedOutWhenTheShopHasItAllOff() {
    Employee optedOut = new Employee();
    optedOut.setStatutory(new Employee.Statutory(true, true, true, null, null));
    StatutoryCalculator.Context c = StatutoryCalculator.context(
        shop(true, true, ProfessionalTaxState.KARNATAKA), optedOut, NOV_2026);
    assertFalse(c.any());
    StatutoryCalculator.Amounts none = StatutoryCalculator.amounts(
        StatutoryCalculator.context(new HrSettings(), new Employee(), NOV_2026), true,
        PayType.MONTHLY, new BigDecimal("18000"), List.of(e(EarningKind.BASE, "18000")),
        new BigDecimal("18000"));
    assertNull(none.statutory());
    assertTrue(none.deductions().isEmpty());
  }

  @Test
  void aYearlyCtcLeavesRoomForTheEmployersPfAndEsi() {
    StatutoryRates.Pf pfRates = StatutoryRates.pf(NOV_2026);
    StatutoryRates.Esi esiRates = StatutoryRates.esi(NOV_2026);
    // 3,60,000 a year, no split: PF wages above the ceiling, so the employer's PF is 3,000
    assertMoney("27000", StatutoryCalculator.ctcMonthly(new BigDecimal("360000"),
        BigDecimal.ONE, true, false, pfRates, esiRates));
    // Basic 40 % counts as half: M + 12 % × M / 2 = 30,000
    BigDecimal half = StatutoryCalculator.pfShare(new SalaryStructure(true, 40, 0,
        new ArrayList<>()));
    assertMoney("28301.88", StatutoryCalculator.ctcMonthly(new BigDecimal("360000"), half,
        true, false, pfRates, esiRates));
    // 2,40,000 a year with PF and ESI: M × (1 + 0.12 + 0.0325) = 20,000
    assertMoney("17353.57", StatutoryCalculator.ctcMonthly(new BigDecimal("240000"),
        BigDecimal.ONE, true, true, pfRates, esiRates));
    // nothing on: CTC ÷ 12
    assertMoney("30000", StatutoryCalculator.ctcMonthly(new BigDecimal("360000"),
        BigDecimal.ONE, false, false, pfRates, esiRates));
  }
}
