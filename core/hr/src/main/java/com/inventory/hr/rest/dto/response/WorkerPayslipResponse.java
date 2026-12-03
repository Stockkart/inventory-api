package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.SalaryPaymentStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * {@code GET /hr/worker/payslips/{lineId}} (team-app-pay A2.2): one finalised payslip of the
 * worker, as the PDF shows it. Amounts stay out of {@code toString}.
 */
@Data
@NoArgsConstructor
public class WorkerPayslipResponse {
  private String lineId;
  private String period;
  private String fromDate;
  private String toDate;
  private PayType payType;
  @ToString.Exclude private BigDecimal rateAmount;
  private PayrollLine.DayCounts dayCounts;
  @ToString.Exclude private List<PayrollLine.EarningItem> earnings = new ArrayList<>();
  @ToString.Exclude private List<PayrollLine.DeductionItem> deductions = new ArrayList<>();
  /** The employer's PF and ESI and what they were worked out on; null = none on. */
  @ToString.Exclude private PayrollLine.Statutory statutory;
  @ToString.Exclude private BigDecimal gross;
  @ToString.Exclude private BigDecimal totalDeductions;
  @ToString.Exclude private BigDecimal rounding;
  @ToString.Exclude private BigDecimal net;
  @ToString.Exclude private BigDecimal advanceOutstandingAfter;
  private SalaryPaymentStatus paymentStatus;
  private String paidAt;
  private HrPaymentMethod paymentMethod;
  private String uan;
  private String esiNumber;
}
