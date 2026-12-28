package com.inventory.hr.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What a leave request would cost before it is sent (R6.13): working days, and for a paid type
 * with a quota the balance left. {@code exceedsBalance} tells the UI to suggest an unpaid type.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LeavePreviewResponse {
  private BigDecimal days;
  private boolean paid;
  /** null = no limit. */
  private BigDecimal available;
  private boolean exceedsBalance;
  private String leaveYear;
  /** The type's "max days in a row"; null = no limit (team-app-fixes R9). */
  private Integer maxConsecutiveDays;
  /**
   * Working days in a row this request would make with the employee's touching requests of the
   * same type; null when the type has no limit.
   */
  private BigDecimal consecutiveDays;
  /**
   * True when sending would be refused; {@link #blockedCode} and {@link #blockedMessage} say why.
   */
  private boolean blocked;
  /** {@code HR_LEAVE_MAX_CONSECUTIVE} when blocked; null otherwise. */
  private String blockedCode;
  /** e.g. "Casual leave: at most 3 days in a row"; null when not blocked. */
  private String blockedMessage;

  public LeavePreviewResponse(BigDecimal days, boolean paid, BigDecimal available,
      boolean exceedsBalance, String leaveYear) {
    this.days = days;
    this.paid = paid;
    this.available = available;
    this.exceedsBalance = exceedsBalance;
    this.leaveYear = leaveYear;
  }
}
