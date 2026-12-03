// Feature: payroll-statutory, Property: a CTC's month leaves exactly the employer's PF and ESI
package com.inventory.hr.service.payroll;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.StatutorySettings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * For any CTC, split and switches, the month worked out from a yearly CTC plus the employer's PF
 * and ESI on it is the CTC ÷ 12 to within two paise (never more when they are on); and for any pay the employee's
 * PF, ESI and professional tax are never negative and never more than the pay.
 *
 * <p><b>Validates: Requirements payroll statutory T2, T3, T6</b>
 */
class StatutoryProperties {

  private static final LocalDate ON = LocalDate.of(2026, 11, 30);

  @Property(tries = 500)
  void aCtcsMonthPlusTheEmployersShareIsTheCtcOverTwelve(
      @ForAll @IntRange(min = 60000, max = 6000000) int ctc,
      @ForAll @IntRange(min = 1, max = 100) int basicPercent,
      @ForAll boolean split,
      @ForAll boolean pf,
      @ForAll boolean esi) {
    StatutoryRates.Pf pfRates = StatutoryRates.pf(ON);
    StatutoryRates.Esi esiRates = StatutoryRates.esi(ON);
    BigDecimal share = split ? StatutoryCalculator.pfShare(
        new com.inventory.hr.domain.model.SalaryStructure(true, basicPercent, 0,
            new java.util.ArrayList<>())) : BigDecimal.ONE;
    BigDecimal m = StatutoryCalculator.ctcMonthly(BigDecimal.valueOf(ctc), share, pf, esi,
        pfRates, esiRates);
    BigDecimal employerPf = pf
        ? share.multiply(m).min(pfRates.ceiling()).multiply(new BigDecimal("0.12"))
        : BigDecimal.ZERO;
    BigDecimal employerEsi = esi ? m.multiply(new BigDecimal("0.0325")) : BigDecimal.ZERO;
    BigDecimal month = m.add(employerPf).add(employerEsi);
    BigDecimal target = BigDecimal.valueOf(ctc).divide(BigDecimal.valueOf(12), 10,
        RoundingMode.HALF_UP);
    BigDecimal gap = target.subtract(month);
    // with PF or ESI on the paise are rounded down; with both off it is CTC ÷ 12 rounded half up
    boolean neverMore = !(pf || esi) || gap.signum() >= 0;
    assertTrue(neverMore && gap.abs().compareTo(new BigDecimal("0.02")) < 0,
        "CTC " + ctc + ": month " + m + " + employer " + employerPf + " / " + employerEsi
            + " vs " + target);
  }

  @Property(tries = 500)
  void theEmployeesSharesAreNeverNegativeNorMoreThanThePay(
      @ForAll @IntRange(min = 0, max = 300000) int pay,
      @ForAll @IntRange(min = 0, max = 100) int basicPercent,
      @ForAll boolean covered) {
    HrSettings s = new HrSettings();
    s.setStatutory(new StatutorySettings(true, true, true,
        com.inventory.hr.domain.model.enums.ProfessionalTaxState.MAHARASHTRA));
    StatutoryCalculator.Context c = StatutoryCalculator.context(s, new Employee(), ON);
    BigDecimal gross = BigDecimal.valueOf(pay);
    BigDecimal basic = gross.multiply(BigDecimal.valueOf(basicPercent))
        .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    List<PayrollLine.EarningItem> earnings = List.of(
        new PayrollLine.EarningItem(EarningKind.BASIC, "Basic", basic),
        new PayrollLine.EarningItem(EarningKind.SPECIAL_ALLOWANCE, "Special",
            gross.subtract(basic)));
    StatutoryCalculator.Amounts a = StatutoryCalculator.amounts(c, covered, PayType.MONTHLY,
        gross, earnings, gross);
    for (PayrollLine.DeductionItem d : a.deductions()) {
      assertTrue(d.getAmount().signum() > 0, d.getLabel() + " " + d.getAmount());
    }
    // 12 % + 0.75 % + at most ₹300 of tax: within the pay once it is above ₹2,500
    if (pay >= 2500) {
      assertTrue(a.employeeTotal().compareTo(gross) <= 0, a.employeeTotal() + " vs " + gross);
    }
  }
}
