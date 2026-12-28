package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A worker's request to change the name or phone on their account and employee record
 * (team-app-fixes R10): the values asked for and the employee's values when asked, until an
 * ADD_EDIT_EMPLOYEES holder approves or rejects it. At most one PENDING request per employee, kept
 * by the partial unique index {@code shop_employee_open_unique}; a new edit replaces the values of
 * the open one. Photos never come here: they change at once.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_profile_change_requests")
public class ProfileChangeRequest {

  @Id private String id;
  private String shopId;
  private String employeeId;
  /** The worker's login that asked. */
  private String userId;
  /** What the worker asked for, already normalised (name trimmed, 10-digit phone). */
  private Details requested;
  /** The employee's name and phone when the request was made or last replaced. */
  private Details before;
  private ProfileChangeStatus status;
  private Instant createdAt;
  /** Moves when a new edit replaces the requested values. */
  private Instant updatedAt;
  /** null while PENDING. */
  private Instant decidedAt;
  /** null while PENDING; the worker's own id for WITHDRAWN. */
  private String decidedByUserId;
  /** The approver's note on approve or reject; null = none. */
  private String note;

  /** A name and a phone; the phone stays out of {@code toString}. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Details {
    private String name;
    @ToString.Exclude private String phone;
  }
}
