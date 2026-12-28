package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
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
   * The break of one employee: each field from the employee when set, else from the shop. null
   * when the start or the length is missing (no break), or the window plus buffer would run past
   * midnight.
   */
  public record BreakRule(LocalTime start, int minutes, int bufferMinutes) {

    public LocalTime end() {
      return start.plusMinutes(minutes);
    }

    public static BreakRule of(Employee employee, HrSettings settings) {
      String start = employee != null && employee.getBreakStart() != null
          ? employee.getBreakStart() : settings != null ? settings.getBreakStart() : null;
      Integer minutes = employee != null && employee.getBreakMinutes() != null
          ? employee.getBreakMinutes() : settings != null ? settings.getBreakMinutes() : null;
      Integer buffer = employee != null && employee.getBreakBufferMinutes() != null
          ? employee.getBreakBufferMinutes()
          : settings != null ? settings.getBreakBufferMinutes() : null;
      return of(HrDateUtils.parseTime(start), minutes, buffer);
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
      return new BreakRule(start, minutes, b);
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
    Integer total = null;
    for (AttendanceSession s : sessions) {
      Integer m = minutes(s);
      if (m != null) {
        total = (total == null ? 0 : total) + m;
      }
    }
    return total;
  }

  /** Worked minutes and break flags of the sessions under {@code rule} (null = no break). */
  public static Worked worked(List<AttendanceSession> sessions, BreakRule rule) {
    Integer total = completeMinutes(sessions);
    if (total == null) {
      return Worked.NONE;
    }
    if (rule == null) {
      return new Worked(total, 0, false);
    }
    LocalTime bs = rule.start();
    LocalTime be = rule.end();
    boolean tookBreak = false;
    boolean lateFromBreak = false;
    for (int i = 0; i + 1 < sessions.size(); i++) {
      LocalTime out = HrDateUtils.parseTime(sessions.get(i).getOut());
      LocalTime nextIn = HrDateUtils.parseTime(sessions.get(i + 1).getIn());
      if (out == null || nextIn == null) {
        continue;
      }
      if (out.isBefore(be) && nextIn.isAfter(bs)) {
        tookBreak = true;
      }
      if (!out.isBefore(bs) && !out.isAfter(be)
          && nextIn.isAfter(be.plusMinutes(rule.bufferMinutes()))) {
        lateFromBreak = true;
      }
    }
    int deducted = 0;
    if (!tookBreak) {
      for (AttendanceSession s : sessions) {
        if (minutes(s) == null) {
          continue;
        }
        LocalTime in = HrDateUtils.parseTime(s.getIn());
        LocalTime out = HrDateUtils.parseTime(s.getOut());
        LocalTime from = in.isAfter(bs) ? in : bs;
        LocalTime to = out.isBefore(be) ? out : be;
        if (to.isAfter(from)) {
          deducted += (int) Duration.between(from, to).toMinutes();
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

  private static Integer minutes(AttendanceSession s) {
    if (s == null) {
      return null;
    }
    LocalTime in = HrDateUtils.parseTime(s.getIn());
    LocalTime out = HrDateUtils.parseTime(s.getOut());
    if (in == null || out == null || !out.isAfter(in)) {
      return null;
    }
    return (int) Duration.between(in, out).toMinutes();
  }
}
