package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A profile change request (team-app-fixes R10): the requested name and phone and, for the
 * manager's before/after, the employee's values when asked. The phones stay out of {@code
 * toString}.
 */
@Data
@NoArgsConstructor
public class ProfileChangeRequestResponse {
  private String id;
  private String employeeId;
  /** Manager list only; null on the worker's own view. */
  private String employeeCode;
  /** The employee's current name (manager list only). */
  private String employeeName;
  private Values requested;
  private Values before;
  private ProfileChangeStatus status;
  private Instant createdAt;
  private Instant updatedAt;
  private Instant decidedAt;
  private String decidedByUserId;
  private String note;

  /** A name and a 10-digit phone. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Values {
    private String name;
    @ToString.Exclude private String phone;
  }
}
