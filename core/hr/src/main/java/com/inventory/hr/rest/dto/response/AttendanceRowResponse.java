package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.DayStatus;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.service.DayStatusResolver;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One resolved employee-day (daily register, save response). */
@Data
@NoArgsConstructor
public class AttendanceRowResponse {
  private String employeeId;
  private String code;
  private String name;
  /** null = not given. */
  private String designation;
  private String date;
  private DayStatus status;
  private DayStatusResolver.Source source;
  /** true = half-day leave; {@code otherHalf} says what the rest of the day is. */
  private boolean halfDayLeave;
  private DayStatus otherHalf;
  /** Approved leave shown on this day; null = none. */
  private String leaveRequestId;
  private boolean late;
  /** Back from the break after break end + buffer (team-app-fixes R14.3); display only. */
  private boolean lateFromBreak;
  private String inTime;
  /** The last check-out of the stored mark. */
  private String outTime;
  /**
   * The stored mark's check-in → check-out sessions, oldest first (R13.2); a day stored before
   * sessions is its one {@code [inTime, outTime]} session. Empty when no mark (or no times) is
   * shown.
   */
  private List<AttendanceSession> sessions = new ArrayList<>();
  /**
   * Night hours (employee-shifts S6.3, S6.5): the employee's hours this day cross midnight, and
   * an {@code HH:mm} time of the day before this one, or earlier than the time before it, is on
   * the next morning (shown "06:10 (+1)"). null = the hours do not cross midnight and every time
   * is on {@code date}.
   */
  private String nextMorningBefore;
  /** Σ complete sessions after the break rule; null when no session is complete. */
  private Integer workedMinutes;
  /** Minutes the break rule took off {@code workedMinutes} (R14.2); 0 = none. */
  private int breakDeductedMinutes;
  private int overtimeMinutes;
  private boolean autoHalfDay;
  private String note;
  /** Who stored the mark and when; null = derived day. */
  private Instant markedAt;
  private String markedByUserId;
  /** The day's month is locked by payroll. */
  private boolean locked;
  /**
   * Where the stored mark shown came from (MANUAL, BULK_PRESENT, SELF_CHECK_IN or BIOMETRIC_APP;
   * a mark stored without one is MANUAL); null = no stored mark shown. Not the same as {@code source}, which
   * says what decided the status.
   */
  private AttendanceSource markSource;
  /**
   * Day from punches with an odd number of punches that is over (R4.4, R13.4): the last
   * session has no check-out and adds 0.
   */
  private boolean missingCheckOut;
  /**
   * Daily register, day marked by hand only (R15.2): the sessions of the day's punches, so
   * the register can show "App: 09:02–18:10" under the mark. Empty otherwise.
   */
  private List<AttendanceSession> punchSessions = new ArrayList<>();
  /**
   * Flags of the day's punches (OUTSIDE_SHOP, LOW_ACCURACY, NO_LOCATION, FAKE_LOCATION,
   * RECORDED_OFFLINE) (R8.4). Empty = none.
   */
  private List<PunchFlag> flags = new ArrayList<>();
  /**
   * Source of the day's earliest punch (SELF or BIOMETRIC_APP), read from the day's punches;
   * null when the day has no punch. Daily register only.
   */
  private PunchSource punchSource;
  /**
   * A hand-made mark, change or clear of this day must carry a reason (R7.2): Biometric app
   * check-in is on for the shop and the employee has an active paired phone.
   */
  private boolean markReasonRequired;
  /**
   * "No punch yet" hint (R7.7–R7.8): the row is today's, Biometric app check-in is on, the
   * employee has an active paired phone, and the day has neither a punch nor a stored mark.
   */
  private boolean noPunchYet;
  /**
   * Away alerts (away-alerts L4.4): the stretches of the day that count (long enough and, with
   * "only during work hours", in work hours), oldest first. Daily register only; empty = none.
   * Display only: never changes worked minutes, half-day or pay.
   */
  private List<AwaySession> awaySessions = new ArrayList<>();
  /** Σ minutes of {@code awaySessions}; null when there are none. */
  private Integer awayMinutes;

  /** One away stretch: {@code HH:mm} Asia/Kolkata. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AwaySession {
    private String from;
    /** null = still away, or the day ended without a return or check-out. */
    private String to;
  }
}
