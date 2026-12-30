package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import com.inventory.hr.domain.model.enums.AttendanceRequestStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One attendance request, for the worker's app and the manager's Requests tab. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AttendanceRequestResponse {
  private String id;
  private String employeeId;
  private String employeeCode;
  private String employeeName;
  private String date;
  private String checkIn;
  private String checkOut;
  private AttendanceRequestReason reason;
  private String note;
  private AttendanceRequestStatus status;
  private String approvedCheckIn;
  private String approvedCheckOut;
  private String decisionNote;
  private Instant decidedAt;
  private Instant createdAt;
  /** Sessions asked for (team-app-fixes R13.6); null = the single checkIn/checkOut pair. */
  private List<AttendanceSession> sessions;
  /** Sessions approved; null = the single approvedCheckIn/approvedCheckOut pair. */
  private List<AttendanceSession> approvedSessions;
  /**
   * The person's hours on {@code date} cross midnight (employee-shifts S6.3): a time before this
   * ({@code HH:mm}), or earlier than the one before it, is on the next morning. Null = same-day
   * hours; every time is on {@code date}.
   */
  private String nextMorningBefore;
}
