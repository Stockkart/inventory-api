package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import java.util.List;
import lombok.Data;

/** {@code POST /hr/worker/attendance-requests}. */
@Data
public class CreateAttendanceRequestRequest {
  /** yyyy-MM-dd: today or up to 7 days back (Asia/Kolkata). */
  private String date;
  /** HH:mm; null = not asked. At least one of the two. */
  private String checkIn;
  private String checkOut;
  /**
   * Several check-in → check-out stretches (team-app-fixes R13.6), oldest first, at most 10; each
   * needs {@code in}, only the last may leave {@code out} empty, each time at least 5 minutes
   * after the one before. When sent (not empty) {@code checkIn}/{@code checkOut} are ignored.
   */
  private List<AttendanceSession> sessions;
  private AttendanceRequestReason reason;
  /** Required for OTHER; at most 200 characters. */
  private String note;
}
