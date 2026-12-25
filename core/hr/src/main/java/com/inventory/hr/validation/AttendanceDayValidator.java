package com.inventory.hr.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.ManualMarkReason;
import com.inventory.hr.rest.dto.request.MarkUnmarkedPresentRequest;
import com.inventory.hr.rest.dto.request.SaveAttendanceDaysRequest;
import com.inventory.hr.utils.HrDateUtils;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Attendance input (design "Memory" caps): at most 500 rows per save and 31 dates
 * per mark-unmarked call, strict dates and times, in-time before out-time, no future dates
 * ("today" is Asia/Kolkata).
 */
@Component
public class AttendanceDayValidator {

  public static final int MAX_ROWS = 500;
  public static final int MAX_DATES = 31;
  public static final int MAX_NOTE_LENGTH = 200;
  /** Most check-in → check-out sessions one day may have (team-app-fixes R13.6). */
  public static final int MAX_SESSIONS = 10;
  /** Free text of an {@link ManualMarkReason#OTHER} hand-mark reason (R7.3). */
  public static final int MAX_REASON_LENGTH = 200;
  /** R7.4: a hand-made mark of a paired employee was saved without a (complete) reason. */
  public static final String REASON_REQUIRED =
      "A reason is required when the employee uses the Attendance app";
  /** Request value that clears a stored mark. */
  public static final String UNMARKED = "UNMARKED";

  /** Checks a save; returns nothing, throws {@link ValidationException} on the first problem. */
  public void validateSave(SaveAttendanceDaysRequest request, LocalDate today) {
    if (request == null || request.getRows() == null || request.getRows().isEmpty()) {
      throw new ValidationException("Send at least one attendance row");
    }
    if (request.getRows().size() > MAX_ROWS) {
      throw new ValidationException("Send at most " + MAX_ROWS + " attendance rows at a time");
    }
    Set<String> keys = new HashSet<>();
    for (SaveAttendanceDaysRequest.Row row : request.getRows()) {
      if (row == null || !StringUtils.hasText(row.getEmployeeId())) {
        throw new ValidationException("employeeId is required on every row");
      }
      LocalDate date = requireDate("date", row.getDate());
      requireNotFuture(date, today);
      if (!keys.add(row.getEmployeeId() + "|" + row.getDate())) {
        throw new ValidationException("Each employee and date may appear only once");
      }
      parseStatus(row.getStatus());
      if (row.getSessions() != null && !row.getSessions().isEmpty()) {
        validateSessions(row.getSessions(), 0);
      } else {
        LocalTime in = optionalTime("inTime", row.getInTime());
        LocalTime out = optionalTime("outTime", row.getOutTime());
        if (in != null && out != null && !out.isAfter(in)) {
          throw new ValidationException("Out-time must be after in-time on the same day");
        }
      }
      if (row.getNote() != null && row.getNote().length() > MAX_NOTE_LENGTH) {
        throw new ValidationException("A note may have at most " + MAX_NOTE_LENGTH
            + " characters");
      }
      validateReasonText(row.getReasonText());
    }
  }

  /**
   * Sessions of one day (team-app-fixes R13.6): 1 to {@value #MAX_SESSIONS}, oldest first, every
   * session with an {@code in}, only the last one may leave {@code out} empty, and every time
   * more than {@code minStepMinutes} after the one before it (0 = simply later; requests use 4,
   * i.e. at least 5 minutes, so the punches they become are not dropped as duplicates). No
   * overnight sessions.
   */
  public static void validateSessions(List<AttendanceSession> sessions, int minStepMinutes) {
    if (sessions == null || sessions.isEmpty()) {
      throw new ValidationException("Give at least one check-in time");
    }
    if (sessions.size() > MAX_SESSIONS) {
      throw new ValidationException("A day may have at most " + MAX_SESSIONS + " sessions");
    }
    LocalTime previous = null;
    for (int i = 0; i < sessions.size(); i++) {
      AttendanceSession s = sessions.get(i);
      if (s == null || s.getIn() == null || s.getIn().isEmpty()) {
        throw new ValidationException("Every session needs a check-in time");
      }
      LocalTime in = HrDateUtils.parseTime(s.getIn());
      if (in == null) {
        throw new ValidationException("Check-in must be a time like 09:30");
      }
      boolean last = i == sessions.size() - 1;
      LocalTime out = s.getOut() == null || s.getOut().isEmpty() ? null
          : HrDateUtils.parseTime(s.getOut());
      if (out == null && s.getOut() != null && !s.getOut().isEmpty()) {
        throw new ValidationException("Check-out must be a time like 18:30");
      }
      if (out == null && !last) {
        throw new ValidationException("Only the last session may be without a check-out time");
      }
      for (LocalTime t : out != null ? List.of(in, out) : List.of(in)) {
        // previous + step past midnight leaves no room for a later time on the same day
        boolean noRoom = previous != null
            && previous.plusMinutes(minStepMinutes).isBefore(previous);
        if (previous != null && (noRoom || !t.isAfter(previous.plusMinutes(minStepMinutes)))) {
          throw new ValidationException(minStepMinutes > 0
              ? "Each time must be at least " + (minStepMinutes + 1)
                  + " minutes after the one before"
              : "Each time must be after the one before (no overnight sessions)");
        }
        previous = t;
      }
    }
  }

  /**
   * R7.3: reason text longer than 200 characters (after trimming) cannot be saved, whether or
   * not a reason is required. Whether a reason is <em>needed</em> is the service's call, since
   * it depends on the shop switch and the employee's pairing.
   */
  static void validateReasonText(String reasonText) {
    if (reasonText != null && reasonText.trim().length() > MAX_REASON_LENGTH) {
      throw new ValidationException("A reason may have at most " + MAX_REASON_LENGTH
          + " characters");
    }
  }

  /**
   * A usable reason (R7.3): a quick pick other than OTHER, or OTHER with 1–200 characters of text
   * after trimming (whitespace-only counts as empty).
   */
  public static boolean isCompleteReason(ManualMarkReason reason, String reasonText) {
    if (reason == null) {
      return false;
    }
    if (reason != ManualMarkReason.OTHER) {
      return true;
    }
    String text = reasonText != null ? reasonText.trim() : "";
    return !text.isEmpty() && text.length() <= MAX_REASON_LENGTH;
  }

  /**
   * The reason as HR history stores it: the quick pick's name, or {@code "OTHER: <text>"} with
   * the trimmed text. Null when {@link #isCompleteReason} is false.
   */
  public static String reasonLabel(ManualMarkReason reason, String reasonText) {
    if (!isCompleteReason(reason, reasonText)) {
      return null;
    }
    return reason == ManualMarkReason.OTHER ? "OTHER: " + reasonText.trim() : reason.name();
  }

  /**
   * The stored status for a row value; null for {@link #UNMARKED} (clear the mark). LEAVE is
   * refused: leave days come only from leave requests (D4).
   */
  public AttendanceStatus parseStatus(String status) {
    if (!StringUtils.hasText(status)) {
      throw new ValidationException("status is required on every row");
    }
    String s = status.trim().toUpperCase();
    if (UNMARKED.equals(s)) {
      return null;
    }
    if ("LEAVE".equals(s)) {
      throw new ValidationException("Use 'Record leave' to mark a leave day");
    }
    try {
      return AttendanceStatus.valueOf(s);
    } catch (IllegalArgumentException e) {
      throw new ValidationException("Unknown attendance status: " + status);
    }
  }

  /** Sorted distinct dates (at most 31), none in the future. */
  public List<LocalDate> validateMarkUnmarked(MarkUnmarkedPresentRequest request,
      LocalDate today) {
    if (request == null || request.getDates() == null || request.getDates().isEmpty()) {
      throw new ValidationException("Send at least one date");
    }
    TreeSet<LocalDate> dates = new TreeSet<>();
    for (String value : request.getDates()) {
      LocalDate date = requireDate("dates", value);
      requireNotFuture(date, today);
      dates.add(date);
    }
    if (dates.size() > MAX_DATES) {
      throw new ValidationException("Send at most " + MAX_DATES + " dates at a time");
    }
    validateReasonText(request.getReasonText());
    // no same-calendar-month rule: a salary month (PayCycle) may span two calendar months, and
    // the lock check covers every salary month the dates touch
    if (request.getEmployeeIds() != null) {
      for (String id : request.getEmployeeIds()) {
        if (!StringUtils.hasText(id)) {
          throw new ValidationException("employeeIds may not contain blanks");
        }
      }
      if (request.getEmployeeIds().size() > MAX_ROWS) {
        throw new ValidationException("Send at most " + MAX_ROWS + " employees at a time");
      }
    }
    return List.copyOf(dates);
  }

  public LocalDate requireDate(String field, String value) {
    LocalDate date = HrDateUtils.parseDate(value);
    if (date == null) {
      throw new ValidationException(field + " must be a date like 2025-04-30");
    }
    return date;
  }

  public YearMonth requirePeriod(String value) {
    YearMonth period = HrDateUtils.parsePeriod(value);
    if (period == null) {
      throw new ValidationException("period must be a month like 2025-04");
    }
    return period;
  }

  private static void requireNotFuture(LocalDate date, LocalDate today) {
    if (date.isAfter(today)) {
      throw new ValidationException("Attendance cannot be marked for a future date");
    }
  }

  private static LocalTime optionalTime(String field, String value) {
    if (value == null || value.isEmpty()) {
      return null;
    }
    LocalTime time = HrDateUtils.parseTime(value);
    if (time == null) {
      throw new ValidationException(field + " must be a time like 09:30");
    }
    return time;
  }
}
