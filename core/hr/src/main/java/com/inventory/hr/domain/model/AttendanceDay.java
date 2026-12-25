package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One marked employee-day; unique {@code (shopId, employeeId, date)}. Only marked days are stored:
 * unmarked days, derived week-offs and holidays, and approved leave are worked out on read (D3).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_attendance_days")
public class AttendanceDay {

  @Id private String id;
  private String shopId;
  private String employeeId;
  /** yyyy-MM-dd. */
  private String date;
  /**
   * Calendar YYYY-MM of {@code date}; informational only (nothing queries it). It is NOT the
   * salary month: lock checks map {@code date} through {@code PayCycle}.
   */
  private String period;
  private AttendanceStatus status;
  /** HH:mm; null = not entered. */
  private String inTime;
  /** HH:mm of the last check-out; null = not entered (or no check-out yet). */
  private String outTime;
  /**
   * Every check-in → check-out stretch, oldest first (team-app-fixes R13.2); {@code inTime} is the
   * first session's in and {@code outTime} the last check-out. null or empty = a day stored before
   * sessions existed, read as the one session {@code [inTime, outTime]} ({@code DaySessions.of}).
   */
  private List<AttendanceSession> sessions;
  /**
   * Σ minutes of the complete sessions after the break rule, as worked out when stored; registers
   * and payroll work it out again on read ({@code DayStatusResolver}). null = no times entered.
   */
  private Integer workedMinutes;
  /** true = PRESENT turned HALF_DAY because worked hours were below the half-day rule; null = false. */
  private Boolean autoHalfDay;
  /** null = MANUAL. */
  private AttendanceSource source;
  /** null = none. */
  private String note;
  /** When the mark was stored (for SELF_CHECK_IN: when it was last derived). */
  private Instant markedAt;
  /** Who stored it; null on a SELF_CHECK_IN day (derived from punches). */
  private String markedByUserId;
  /**
   * SELF_CHECK_IN only: counted punches the day was derived from; a derived write lands only when
   * its count is ≥ this one (race guard, design D4). null on hand-made marks.
   */
  private Integer punchCount;
  /**
   * Derived days only: an odd number of counted punches (the last session is open) and the day
   * was over at derive time; before sessions existed, exactly one counted punch. Registers work it
   * out again on read ({@code PunchDayService.missingCheckOut}). null on hand-made marks.
   */
  private Boolean missingCheckOut;
}
