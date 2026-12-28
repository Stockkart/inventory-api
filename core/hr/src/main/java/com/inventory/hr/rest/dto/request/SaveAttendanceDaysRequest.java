package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.ManualMarkReason;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code PUT /api/v1/hr/attendance/days}: up to 500 day marks in one call. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SaveAttendanceDaysRequest {

  private List<Row> rows = new ArrayList<>();

  /** One employee-day. {@code status} UNMARKED clears a stored mark. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Row {
    private String employeeId;
    /** yyyy-MM-dd, not in the future (Asia/Kolkata). */
    private String date;
    /** PRESENT, ABSENT, HALF_DAY, WEEK_OFF, HOLIDAY or UNMARKED. Leave goes through leave. */
    private String status;
    /** HH:mm; optional. Ignored when {@code sessions} is sent. */
    private String inTime;
    /** HH:mm; optional, after inTime. Ignored when {@code sessions} is sent. */
    private String outTime;
    private String note;
    /**
     * Why this day is marked by hand (R7.2–R7.3). Required only when Biometric app check-in is on
     * for the shop and the employee has an active paired phone at save time; ignored otherwise
     * unless given, in which case it is still recorded in HR history.
     */
    private ManualMarkReason reason;
    /** Free text for {@link ManualMarkReason#OTHER}: 1–200 characters after trimming. */
    private String reasonText;
    /**
     * Several check-in → check-out stretches (team-app-fixes R13.6), oldest first, at most 10;
     * every session needs {@code in}, only the last may leave {@code out} empty, and each time is
     * after the one before. When sent (not empty) it replaces {@code inTime}/{@code outTime}: the
     * day's in-time is the first in and its out-time the last out. null or empty = the single
     * {@code inTime}/{@code outTime} pair, as before.
     */
    private List<AttendanceSession> sessions;

    /** A row without a reason (the existing shape). */
    public Row(String employeeId, String date, String status, String inTime, String outTime,
        String note) {
      this(employeeId, date, status, inTime, outTime, note, null, null);
    }

    /** A row without sessions. */
    public Row(String employeeId, String date, String status, String inTime, String outTime,
        String note, ManualMarkReason reason, String reasonText) {
      this(employeeId, date, status, inTime, outTime, note, reason, reasonText, null);
    }
  }
}
