package com.inventory.hr.domain.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * How a monthly or yearly salary is split on the payslip (salary-structure S2): Basic is a share
 * of the month's salary, HRA a share of Basic (0 = none), each fixed allowance a rupee amount a
 * month, and the Special allowance whatever is left. The shop has one ({@code
 * HrSettings.salaryStructure}, used when {@code enabled}); a salary revision may carry its own,
 * which then wins for that employee (its {@code enabled} is not read). A daily wage is never split.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SalaryStructure {

  /** Shop structure only: split salaries at all. null = off. */
  private Boolean enabled;
  /** Basic as a percentage of the month's salary, 1–100. */
  private Integer basicPercent;
  /** HRA as a percentage of Basic, 0–100; 0 or null = no HRA. */
  private Integer hraPercent;
  /** Fixed allowances a month (for a whole month; prorated like the rest). */
  private List<Allowance> allowances = new ArrayList<>();

  /** One fixed allowance, e.g. Conveyance ₹1,600 a month. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Allowance {
    private String name;
    private BigDecimal amount;
  }
}
