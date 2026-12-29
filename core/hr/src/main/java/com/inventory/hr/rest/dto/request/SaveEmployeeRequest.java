package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import lombok.Data;
import lombok.ToString;

/**
 * Create (POST) or full update (PUT) of an employee. Pay ({@code payType}, {@code salaryAmount},
 * {@code salaryEffectiveFrom}) is read on create only; later changes go through salary revisions.
 * Payment fields need VIEW_SALARIES; without it they must be left null and keep their value.
 */
@Data
public class SaveEmployeeRequest {
  private String name;
  @ToString.Exclude private String phone;
  @ToString.Exclude private String email;
  private String designation;
  /** Blank on create = next {@code EMP-nnn}. Required on update. */
  private String code;
  /** Login to link; null = not linked (on update: unlinks). */
  private String userId;
  /** yyyy-MM-dd. */
  private String joinDate;
  /** HH:mm; both or neither. */
  private String workStart;
  private String workEnd;
  /**
   * Own break (team-app-fixes R14.1), each field on its own; null = the shop's value. Saved as
   * sent, like the hours: leaving one out clears it.
   */
  private String breakStart;
  /** 5–180. */
  private Integer breakMinutes;
  /** 0–60. */
  private Integer breakBufferMinutes;
  /**
   * "Don't watch location while checked in" (away-alerts L2.2); null keeps the stored value (false
   * on create).
   */
  private Boolean awayAlertsExempt;
  private PayType payType;
  @ToString.Exclude private BigDecimal salaryAmount;
  /** YYYY-MM; null = the join month, else this month. */
  private String salaryEffectiveFrom;
  @ToString.Exclude private HrPaymentMethod paymentMethod;
  @ToString.Exclude private String bankAccountNumber;
  @ToString.Exclude private String ifsc;
  @ToString.Exclude private String upiId;
  /**
   * PF / ESI / professional tax choices and ids (statutory T1), replaced as a whole; null keeps
   * the stored value. Needs VIEW_SALARIES, like the payment details.
   */
  @ToString.Exclude private com.inventory.hr.domain.model.Employee.Statutory statutory;
  /** Revision the client last read; required on update (stale = 409), ignored on create. */
  private Long revision;
}
