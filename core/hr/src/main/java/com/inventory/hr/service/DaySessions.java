package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Worked minutes of a day from its check-in → check-out sessions and the break rule
 * (team-app-fixes R13.3–R13.4, R14.2–R14.3). Pure: no repository, clock or Spring bean
 * ({@code DaySessionsProperties}).
 *
 * <ul>
 *   <li>A session counts when it has both times and out is after in; an open session (no out)
 *       adds 0.
 *   <li>Break: when no OUT → IN gap overlaps {@code [breakStart, breakStart + breakMinutes]}, the
 *       minutes the complete sessions spend inside that window are taken off (at most the break
 *       length, so a day that ran through the whole break loses exactly {@code breakMinutes}, and
 *       a day that ended before the break loses nothing). Never below 0.
 *   <li>Late from break: a check-out inside the break window whose next check-in is after break
 *       end + buffer. Display only, like late.
 * </ul>
 */
public final class DaySessions {

  private DaySessions() {}

  /**
   * The break of one employee on one day: each field from the employee when set, else from their
   * shift that day, else from the shop ({@link WorkHours}, employee-shifts S3.1). null when the
   * start or the length is missing (no break), or the window plus buffer would run past midnight;
   * with hours that cross midnight it may run into the next morning (S6.6).
   *
   * @param startMinute the break start in minutes from the work date's midnight: the clock time,
   *     plus a day for a break after midnight in hours that cross it ({@link WorkDates})
   */
  public record BreakRule(LocalTime start, int minutes, int bufferMinutes, int startMinute) {

    public LocalTime end() {
      return start.plusMinutes(minutes);
    }

    /** The break of {@code employee} on {@code date}. */
    public static BreakRule of(Employee employee, HrSettings settings, LocalDate date) {
      return of(WorkHours.forDay(settings, employee, date));
    }

    /**
     * The break part of hours already resolved. In hours that cross midnight a break that starts
     * before the shift's start clock is on the next morning (S6.6).
     */
    public static BreakRule of(WorkHours.DayHours hours) {
      if (!WorkDates.overnight(hours)) {
        return of(hours.breakStart(), hours.breakMinutes(), hours.breakBufferMinutes());
      }
      LocalTime start = hours.breakStart();
      Integer minutes = hours.breakMinutes();
      if (start == null || minutes == null || minutes <= 0) {
        return null;
      }
      int b = hours.breakBufferMinutes() != null && hours.breakBufferMinutes() > 0
          ? hours.breakBufferMinutes() : 0;
      int startMinute = WorkDates.minuteOf(start)
          + (start.isBefore(hours.start()) ? WorkDates.DAY_MINUTES : 0);
      if (startMinute + minutes + b >= 2 * WorkDates.DAY_MINUTES) {
        return null;
      }
      return new BreakRule(start, minutes, b, startMinute);
    }

    static BreakRule of(LocalTime start, Integer minutes, Integer buffer) {
      if (start == null || minutes == null || minutes <= 0) {
        return null;
      }
      int b = buffer != null && buffer > 0 ? buffer : 0;
      int startMinute = start.getHour() * 60 + start.getMinute();
      if (startMinute + minutes + b >= 24 * 60) {
        return null;
      }
      return new BreakRule(start, minutes, b, startMinute);
    }
  }

  /**
   * @param workedMinutes Σ complete sessions minus the break taken off; null when no session is
   *     complete (the existing "no in and out time" meaning)
   * @param breakDeductedMinutes minutes the break rule took off; 0 = none
   * @param lateFromBreak R14.3
   */
  public record Worked(Integer workedMinutes, int breakDeductedMinutes, boolean lateFromBreak) {
    public static final Worked NONE = new Worked(null, 0, false);
  }

  /**
   * The day's sessions: the stored list, or for a day stored before sessions existed the one
   * session {@code [inTime, outTime]}; empty when the day has no in-time.
   */
  public static List<AttendanceSession> of(AttendanceDay day) {
    if (day == null) {
      return List.of();
    }
    return of(day.getSessions(), day.getInTime(), day.getOutTime());
  }

  /** {@code sessions} when not empty, else {@code [in, out]} when {@code in} is set, else empty. */
  public static List<AttendanceSession> of(List<AttendanceSession> sessions, String in,
      String out) {
    if (sessions != null && !sessions.isEmpty()) {
      return List.copyOf(sessions);
    }
    if (in == null || in.isEmpty()) {
      return List.of();
    }
    return List.of(new AttendanceSession(in, out == null || out.isEmpty() ? null : out));
  }

  /** Σ (out − in) over complete sessions; null when none is complete. */
  public static Integer completeMinutes(List<AttendanceSession> sessions) {
    return completeMinutes(sessions, WorkDates.Reading.SAME_DAY);
  }

  /**
   * Σ (out − in) over complete sessions, the times read by {@code reading} (across midnight in
   * hours that cross it, employee-shifts S6.3); null when none is complete.
   */
  public static Integer completeMinutes(List<AttendanceSession> sessions,
      WorkDates.Reading reading) {
    Integer[] m = reading.sessionMinutes(sessions);
    Integer total = null;
    for (int i = 0; i < sessions.size(); i++) {
      Integer minutes = minutes(m, i);
      if (minutes != null) {
        total = (total == null ? 0 : total) + minutes;
      }
    }
    return total;
  }

  /** Worked minutes and break flags of the sessions under {@code rule} (null = no break). */
  public static Worked worked(List<AttendanceSession> sessions, BreakRule rule) {
    return worked(sessions, rule, WorkDates.Reading.SAME_DAY);
  }

  /**
   * Worked minutes and break flags of the sessions under {@code rule} (null = no break), the
   * times read by {@code reading} (employee-shifts S6.3).
   */
  public static Worked worked(List<AttendanceSession> sessions, BreakRule rule,
      WorkDates.Reading reading) {
    Integer total = completeMinutes(sessions, reading);
    if (total == null) {
      return Worked.NONE;
    }
    if (rule == null) {
      return new Worked(total, 0, false);
    }
    Integer[] m = reading.sessionMinutes(sessions);
    int bs = rule.startMinute();
    int be = bs + rule.minutes();
    boolean tookBreak = false;
    boolean lateFromBreak = false;
    for (int i = 0; i + 1 < sessions.size(); i++) {
      Integer out = m[2 * i + 1];
      Integer nextIn = m[2 * i + 2];
      if (out == null || nextIn == null) {
        continue;
      }
      if (out < be && nextIn > bs) {
        tookBreak = true;
      }
      if (out >= bs && out <= be && nextIn > be + rule.bufferMinutes()) {
        lateFromBreak = true;
      }
    }
    int deducted = 0;
    if (!tookBreak) {
      for (int i = 0; i < sessions.size(); i++) {
        if (minutes(m, i) == null) {
          continue;
        }
        int from = Math.max(m[2 * i], bs);
        int to = Math.min(m[2 * i + 1], be);
        if (to > from) {
          deducted += to - from;
        }
      }
      deducted = Math.min(deducted, Math.min(rule.minutes(), total));
    }
    return new Worked(total - deducted, deducted, lateFromBreak);
  }

  /** First in-time of the sessions; null when none. */
  public static String firstIn(List<AttendanceSession> sessions) {
    return sessions.isEmpty() ? null : sessions.get(0).getIn();
  }

  /** The last check-out of the sessions; null when none has one. */
  public static String lastOut(List<AttendanceSession> sessions) {
    for (int i = sessions.size() - 1; i >= 0; i--) {
      if (sessions.get(i).getOut() != null) {
        return sessions.get(i).getOut();
      }
    }
    return null;
  }

  /** A copy that a caller may keep (sessions are mutable beans). */
  public static List<AttendanceSession> copy(List<AttendanceSession> sessions) {
    List<AttendanceSession> out = new ArrayList<>(sessions.size());
    for (AttendanceSession s : sessions) {
      out.add(new AttendanceSession(s.getIn(), s.getOut()));
    }
    return out;
  }

  /** Minutes of session {@code i} of {@code m} (in, out, in, out, …); null unless out > in. */
  private static Integer minutes(Integer[] m, int i) {
    Integer in = m[2 * i];
    Integer out = m[2 * i + 1];
    if (in == null || out == null || out <= in) {
      return null;
    }
    return out - in;
  }
}
