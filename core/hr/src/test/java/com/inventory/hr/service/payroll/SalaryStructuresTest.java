package com.inventory.hr.service.payroll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.SalaryStructure;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Salary structure arithmetic and rules (salary-structure S1–S4). */
class SalaryStructuresTest {

  private static SalaryStructure structure(int basic, int hra, String... allowances) {
    SalaryStructure s = new SalaryStructure(true, basic, hra, new java.util.ArrayList<>());
    for (int i = 0; i < allowances.length; i += 2) {
      s.getAllowances().add(new SalaryStructure.Allowance(allowances[i],
          new BigDecimal(allowances[i + 1])));
    }
    return s;
  }

  private static String parts(List<PayrollLine.EarningItem> items) {
    StringBuilder b = new StringBuilder();
    for (PayrollLine.EarningItem i : items) {
      b.append(i.getLabel()).append('=').append(i.getAmount().toPlainString()).append(' ');
    }
    return b.toString().trim();
  }

  @Test
  void aYearlyCtcIsPaidAsATwelfthAMonth() {
    assertEquals(new BigDecimal("30000.00"),
        SalaryStructures.monthlyRate(PayType.ANNUAL, new BigDecimal("360000")));
    assertEquals(new BigDecimal("41666.67"),
        SalaryStructures.monthlyRate(PayType.ANNUAL, new BigDecimal("500000")));
    assertEquals(new BigDecimal("20000"),
        SalaryStructures.monthlyRate(PayType.MONTHLY, new BigDecimal("20000")));
  }

  @Test
  void theEmployeesOwnStructureWinsThenTheShopsWhenOnNeverForADailyWage() {
    SalaryStructure own = structure(40, 0);
    SalaryStructure shopOn = structure(50, 40);
    SalaryStructure shopOff = structure(50, 40);
    shopOff.setEnabled(false);
    assertSame(own, SalaryStructures.effective(PayType.MONTHLY, own, shopOn));
    assertSame(shopOn, SalaryStructures.effective(PayType.ANNUAL, null, shopOn));
    assertNull(SalaryStructures.effective(PayType.MONTHLY, null, shopOff));
    assertNull(SalaryStructures.effective(PayType.MONTHLY, null, null));
    assertNull(SalaryStructures.effective(PayType.DAILY, own, shopOn));
  }

  @Test
  void aWholeMonthSplitsIntoBasicHraAllowancesAndTheRest() {
    // 20,000: Basic 50 % = 10,000; HRA 40 % of Basic = 4,000; Conveyance 1,600; Special 4,400
    var items = SalaryStructures.split(structure(50, 40, "Conveyance", "1600"),
        new BigDecimal("20000"), new BigDecimal("20000.00"));
    assertEquals("Basic=10000.00 HRA=4000.00 Conveyance=1600.00 Special allowance=4400.00",
        parts(items));
    assertEquals(List.of(EarningKind.BASIC, EarningKind.HRA, EarningKind.ALLOWANCE,
        EarningKind.SPECIAL_ALLOWANCE), items.stream().map(PayrollLine.EarningItem::getKind)
        .toList());
  }

  @Test
  void lossOfPayShrinksEveryPartAndTheyStillAddUpToThePay() {
    // 28 of 30 days of 14,500 = 13,533.33
    var items = SalaryStructures.split(structure(50, 0), new BigDecimal("14500"),
        new BigDecimal("13533.33"));
    assertEquals("Basic=6766.67 Special allowance=6766.66", parts(items));
    BigDecimal sum = items.stream().map(PayrollLine.EarningItem::getAmount)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertEquals(new BigDecimal("13533.33"), sum);
  }

  @Test
  void allowancesThatDoNotFitTheSalaryGiveNoSplit() {
    // Basic 10,000 + allowance 12,000 > 20,000
    assertNull(SalaryStructures.split(structure(50, 0, "Conveyance", "12000"),
        new BigDecimal("20000"), new BigDecimal("20000")));
    assertNull(SalaryStructures.fullMonth(structure(50, 0, "Conveyance", "12000"),
        new BigDecimal("20000")));
  }

  @Test
  void theRulesAreCheckedWithPlainMessages() {
    SalaryStructures.validate(structure(50, 40, "Conveyance", "1600"));
    SalaryStructures.validate(structure(100, 0));
    List<SalaryStructure> bad = List.of(structure(0, 0), structure(101, 0), structure(50, 101),
        structure(60, 80), structure(50, 0, "", "100"), structure(50, 0, "Food", "0"),
        structure(50, 0, "Food", "10.555"), structure(50, 0, "Food", "100", "food", "200"));
    for (SalaryStructure s : bad) {
      assertThrows(ValidationException.class, () -> SalaryStructures.validate(s), s.toString());
    }
    ValidationException e = assertThrows(ValidationException.class,
        () -> SalaryStructures.validate(structure(60, 80)));
    assertEquals("Basic and HRA together cannot be more than the salary", e.getMessage());
  }
}
