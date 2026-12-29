package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * An employee as the caller may see it. Without VIEW_SALARIES (and in every list row) the pay and
 * payment fields are masked by {@code EmployeeMapper}; {@code payHidden = true} tells the UI that
 * pay was withheld rather than not set.
 */
@Data
@NoArgsConstructor
public class EmployeeResponse {
  private String id;
  private String code;
  private String name;
  @ToString.Exclude private String phone;
  @ToString.Exclude private String email;
  private String designation;
  private String userId;
  private String joinDate;
  private EmployeeStatus status;
  private String exitDate;
  private String workStart;
  private String workEnd;
  /** Own break; null = the shop's value (team-app-fixes R14.1). */
  private String breakStart;
  private Integer breakMinutes;
  private Integer breakBufferMinutes;
  /** Left out of Away alerts (away-alerts L2.2); never null. */
  private boolean awayAlertsExempt;
  /** Pay that applies this month; null when hidden or not set. */
  private PayType payType;
  @ToString.Exclude private BigDecimal salaryAmount;
  /** null when hidden. */
  @ToString.Exclude private List<SalaryRevisionResponse> salaryRevisions;
  /** null when hidden. */
  @ToString.Exclude private HrPaymentMethod paymentMethod;
  /** Full, or {@code XXXXXX1234} when masked. */
  @ToString.Exclude private String bankAccountNumber;
  /** null when hidden. */
  @ToString.Exclude private String ifsc;
  /** Full, or {@code ra***@okaxis} when masked. */
  @ToString.Exclude private String upiId;
  /** PF / ESI / professional tax choices and ids; null without VIEW_SALARIES (statutory T1). */
  @ToString.Exclude private com.inventory.hr.domain.model.Employee.Statutory statutory;
  private boolean payHidden;
  /**
   * True when the employee has an active paired Attendance app phone (R8.12). Set on the employee
   * list and detail; null on self-service views, where it is not computed.
   */
  private Boolean appPaired;
  /** When a manager asked for the worker's profile details (worker-app R8.7); null = never. */
  private Instant profileRequestedAt;
  private Long revision;
  private Instant createdAt;
  private Instant updatedAt;

  @Data
  @NoArgsConstructor
  public static class SalaryRevisionResponse {
    private String effectiveFrom;
    private PayType payType;
    @ToString.Exclude private BigDecimal amount;
    /** This employee's own salary structure; null = the shop's. */
    private com.inventory.hr.domain.model.SalaryStructure structure;
  }
}
