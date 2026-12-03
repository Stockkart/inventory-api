// Feature: salary-structure, Property: the parts of a split always add up to the month's pay
package com.inventory.hr.service.payroll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.SalaryStructure;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Whatever the structure and the days paid, the split never loses or adds a paisa and no part is
 * negative, so payslips, the register and the accounts keep agreeing with today's pay.
 *
 * <p><b>Validates: Requirements salary-structure S4.1, S4.2</b>
 */
class SalaryStructuresProperties {

  @Property(tries = 500)
  void thePartsAddUpToThePayAndNoneIsNegative(
      @ForAll @IntRange(min = 1000, max = 500000) int salary,
      @ForAll @IntRange(min = 1, max = 100) int basicPercent,
      @ForAll @IntRange(min = 0, max = 100) int hraPercent,
      @ForAll @IntRange(min = 0, max = 3) int allowanceCount,
      @ForAll @IntRange(min = 0, max = 31) int paidDays,
      @ForAll @IntRange(min = 28, max = 31) int basis) {
    if (basicPercent * (100 + hraPercent) > 10000 || paidDays > basis) {
      return;
    }
    BigDecimal rate = BigDecimal.valueOf(salary);
    List<SalaryStructure.Allowance> allowances = new ArrayList<>();
    for (int i = 0; i < allowanceCount; i++) {
      allowances.add(new SalaryStructure.Allowance("A" + i, BigDecimal.valueOf(salary / 20 + i)));
    }
    SalaryStructure s = new SalaryStructure(true, basicPercent, hraPercent, allowances);
    BigDecimal base = rate.multiply(BigDecimal.valueOf(paidDays))
        .divide(BigDecimal.valueOf(basis), 2, RoundingMode.HALF_UP);

    List<PayrollLine.EarningItem> items = SalaryStructures.split(s, rate, base);
    if (SalaryStructures.fullMonth(s, rate) == null) {
      assertEquals(null, items);
      return;
    }
    BigDecimal sum = BigDecimal.ZERO;
    for (PayrollLine.EarningItem i : items) {
      assertTrue(i.getAmount().signum() >= 0, i.getLabel() + " " + i.getAmount());
      sum = sum.add(i.getAmount());
    }
    assertEquals(0, sum.compareTo(base), "parts " + sum + " vs pay " + base);
  }
}
