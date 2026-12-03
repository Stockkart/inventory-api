package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * {@code GET /hr/worker/pay} (team-app-pay A4–A6): the worker's own salary, PF/ESI ids, advance,
 * the days counted so far this salary month, and the month under review. Amounts stay out of
 * {@code toString}.
 */
@Data
@NoArgsConstructor
public class WorkerPayResponse {

  /** null = no salary set yet. */
  @ToString.Exclude private Salary salary;
  @ToString.Exclude private Statutory statutory;
  /** null = never had an advance. */
  @ToString.Exclude private Advance advance;
  private Month month;
  /** Last salary month while it is closed and not finalised; null otherwise. */
  private Review review;

  /** The salary in force this month. */
  @Data
  @NoArgsConstructor
  public static class Salary {
    private PayType payType;
    /** As entered: a month's salary, a day's wage or a year's CTC. */
    private BigDecimal amount;
    /** YYYY-MM it applies from. */
    private String effectiveFrom;
    /** A whole month's salary (a CTC less the employer's PF and ESI); the day's wage for DAILY. */
    private BigDecimal monthly;
    /** A whole month split into Basic, HRA, allowances and Special; empty = one amount. */
    private List<Part> split = new ArrayList<>();
  }

  /** One part of the split, e.g. ("Basic", 9,000). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Part {
    private String label;
    private BigDecimal amount;
  }

  /** What is taken this month and the ids for the EPFO and ESIC sites. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Statutory {
    private boolean pf;
    private boolean esi;
    private boolean professionalTax;
    private String uan;
    private String esiNumber;
  }

  /** Still owed, what comes off each month, and the statement (oldest first). */
  @Data
  @NoArgsConstructor
  public static class Advance {
    private BigDecimal outstanding;
    private BigDecimal monthlyDeduction;
    private List<AdvanceStatementResponse.Row> rows = new ArrayList<>();
  }

  /** The current salary month and its days so far (team-app-pay A5; no amounts). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Month {
    private String period;
    private String fromDate;
    private String toDate;
    private PayrollLine.DayCounts days;
  }

  /** The closed month the payroll people are reviewing (team-app-pay A6.1). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Review {
    private String period;
    private String fromDate;
    private String toDate;
    /** yyyy-MM-dd the review should end; it can run late. */
    private String submitBy;
  }
}
