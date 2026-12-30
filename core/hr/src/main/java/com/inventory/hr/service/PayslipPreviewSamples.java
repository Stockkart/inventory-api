package com.inventory.hr.service;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.enums.DeductionKind;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.SalaryPaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * The made-up employee and figures of the payslip preview (payslip-template T4, P10): never a
 * real employee's pay, so anyone who may change the settings may see it without VIEW_SALARIES.
 * Last month's salary of "Ravi Kumar", ₹18,000 a month, with every part of the payslip filled in.
 */
final class PayslipPreviewSamples {

  private PayslipPreviewSamples() {}

  /** A frozen line of last month, as a finalised and paid payroll would hold it. */
  static PayrollLine line(Instant now) {
    LocalDate today = ZonedDateTime.ofInstant(now, com.inventory.hr.utils.HrDateUtils.ZONE)
        .toLocalDate();
    YearMonth month = YearMonth.from(today).minusMonths(1);
    PayrollLine line = new PayrollLine();
    line.setId("preview");
    line.setPeriod(month.toString());
    line.setFromDate(month.atDay(1).toString());
    line.setToDate(month.atEndOfMonth().toString());
    line.setEmployeeSnapshot(new PayrollLine.EmployeeSnapshot("Ravi Kumar", "EMP-001",
        "Sales assistant", "2024-04-01", null, PayType.MONTHLY, money("18000"), 540,
        "100200300400", "3100123456"));
    int days = month.lengthOfMonth();
    line.setDayCounts(new PayrollLine.DayCounts(days, BigDecimal.valueOf(days - 5L), 0,
        BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(4), BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(days), days));
    line.setEarnings(List.of(
        new PayrollLine.EarningItem(EarningKind.BASIC, "Basic", money("9000")),
        new PayrollLine.EarningItem(EarningKind.HRA, "HRA", money("3600")),
        new PayrollLine.EarningItem(EarningKind.SPECIAL_ALLOWANCE, "Special allowance",
            money("5400"))));
    line.setDeductions(List.of(
        new PayrollLine.DeductionItem(DeductionKind.PF, "PF", money("1080")),
        new PayrollLine.DeductionItem(DeductionKind.ESI, "ESI", money("135")),
        new PayrollLine.DeductionItem(DeductionKind.ADVANCE, "Advance recovery", money("1000"))));
    line.setStatutory(new PayrollLine.Statutory(money("9000"), money("1080"), money("749.70"),
        money("330.30"), money("18000"), money("135"), money("585"), BigDecimal.ZERO));
    line.setGross(money("18000"));
    line.setTotalDeductions(money("2215"));
    line.setNetBeforeRounding(money("15785"));
    line.setRounding(BigDecimal.ZERO);
    line.setNet(money("15785"));
    line.setAdvanceOutstandingAfter(money("2000"));
    line.setPaymentStatus(SalaryPaymentStatus.PAID);
    line.setPaidAt(month.plusMonths(1).atDay(1).toString());
    line.setPaymentMethod(HrPaymentMethod.BANK);
    return line;
  }

  /** How the sample employee is paid: by bank transfer to a made-up account. */
  static Employee payee() {
    Employee e = new Employee();
    e.setPaymentMethod(HrPaymentMethod.BANK);
    e.setBankAccountNumber("50100012344321");
    return e;
  }

  private static BigDecimal money(String amount) {
    return new BigDecimal(amount);
  }
}
