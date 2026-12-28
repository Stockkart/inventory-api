package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import com.inventory.hr.domain.model.enums.AttendanceRequestStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A worker's request to mark attendance they could not check in for with the app
 * (team-app-requests-notices R2): a day (today or up to 7 days back), the check-in and/or
 * check-out time, and a reason. A manager with MARK_ATTENDANCE approves it (the times are written
 * as punches with source REQUEST, and the day is derived like app punches) or rejects it. Several
 * requests may exist for the same day.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_attendance_requests")
public class AttendanceRequest {

  @Id private String id;
  private String shopId;
  private String employeeId;
  /** The worker's login that asked. */
  private String userId;
  /** yyyy-MM-dd, Asia/Kolkata. */
  private String date;
  /**
   * HH:mm asked for; null = not asked. At least one of the two is set. With {@code sessions}, the
   * first in and the last out.
   */
  private String checkIn;
  private String checkOut;
  /**
   * Several check-in → check-out stretches asked for (team-app-fixes R13.6), oldest first; null =
   * the single {@code checkIn}/{@code checkOut} pair.
   */
  private List<AttendanceSession> sessions;
  private AttendanceRequestReason reason;
  /** The worker's words; required for OTHER. */
  private String note;
  private AttendanceRequestStatus status;
  /** HH:mm the manager approved (may differ from the asked times); null unless APPROVED. */
  private String approvedCheckIn;
  private String approvedCheckOut;
  /** The sessions approved (may differ from those asked); null unless approved with sessions. */
  private List<AttendanceSession> approvedSessions;
  private String decisionNote;
  private String decidedByUserId;
  private Instant decidedAt;
  private Instant createdAt;
}
