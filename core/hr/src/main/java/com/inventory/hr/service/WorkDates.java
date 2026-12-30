package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Night shifts (employee-shifts S6, D9): which date a punch belongs to, and how the {@code HH:mm}
 * times of a day are read when its hours cross midnight. Pure: no repository, clock or Spring
 * bean ({@code WorkDatesProperties}).
 *
 * <ul>
 *   <li>Hours cross midnight when they come from a shift or own hours and the end is earlier than
 *       the start (S1.1). The shop's own hours never do (S6.9).
 *   <li>The <em>morning cutoff</em> of such a day is the middle of the gap between its end (next
 *       morning) and the next date's start, never after the day's own start: 22:00–06:00 followed
 *       by the same shift gives 14:00.
 *   <li>Work date (S6.2): a punch goes to the previous date when that date's hours cross midnight
 *       and the punch is before its morning cutoff; else to its calendar date.
 *   <li>Reading a day's times (S6.3): stored times stay {@code HH:mm}. On a day whose hours cross
 *       midnight, a time before the morning cutoff, or earlier than the time before it, is on the
 *       next morning, and so is every later time of the day. On any other day every time is on
 *       the date itself, exactly as before night shifts (S6.8).
 * </ul>
 */
public final class WorkDates {

  /** Minutes in a day. */
  public static final int DAY_MINUTES = 24 * 60;

  /** Longest shift or own hours (S1.1, D9). */
  public static final int MAX_HOURS_MINUTES = 16 * 60;

  private WorkDates() {}

  /**
   * How the times of one day are read.
   *
   * @param nextMorningBefore the morning cutoff; null = the day's hours do not cross midnight
   *     and every time is on the date itself
   */
  public record Reading(LocalTime nextMorningBefore) {

    /** A day whose hours do not cross midnight. */
    public static final Reading SAME_DAY = new Reading(null);

    public boolean overnight() {
      return nextMorningBefore != null;
    }

    /**
     * Minutes from the work date's midnight of each time, in the order given (0–2879); null for
     * a missing or malformed time, which also does not move the day on.
     */
    public Integer[] minutes(List<String> times) {
      Integer[] out = new Integer[times.size()];
      int cutoff = overnight() ? minuteOf(nextMorningBefore) : -1;
      boolean next = false;
      int previous = -1;
      for (int i = 0; i < out.length; i++) {
        LocalTime t = HrDateUtils.parseTime(times.get(i));
        if (t == null) {
          continue;
        }
        int m = minuteOf(t);
        if (overnight() && !next && (m < cutoff || m < previous)) {
          next = true;
        }
        previous = m;
        out[i] = next ? m + DAY_MINUTES : m;
      }
      return out;
    }

    /** The times of {@code sessions} as {@link #minutes}: in, out, in, out, … */
    public Integer[] sessionMinutes(List<AttendanceSession> sessions) {
      return minutes(times(sessions));
    }

    /**
     * Whether each of the times is on the next morning, as {@link #minutes} reads them; all false
     * on a day whose hours do not cross midnight.
     */
    public boolean[] nextMorning(List<String> times) {
      Integer[] m = minutes(times);
      boolean[] out = new boolean[m.length];
      for (int i = 0; i < m.length; i++) {
        out[i] = m[i] != null && m[i] >= DAY_MINUTES;
      }
      return out;
    }
  }

  /**
   * The hours cross midnight: they come from a shift or own hours (S6.9) and end earlier than
   * they start.
   */
  public static boolean overnight(WorkHours.DayHours hours) {
    return hours != null && hours.source() != WorkHours.Source.SHOP && hours.start() != null
        && hours.end() != null && hours.end().isBefore(hours.start());
  }

  /** Minutes of the working day: end − start, across midnight when it crosses; null when unusable. */
  public static Integer lengthMinutes(WorkHours.DayHours hours) {
    if (hours == null || hours.start() == null || hours.end() == null) {
      return null;
    }
    int start = minuteOf(hours.start());
    int end = minuteOf(hours.end());
    if (end > start) {
      return end - start;
    }
    return overnight(hours) ? end + DAY_MINUTES - start : null;
  }

  /**
   * How the times of a day with {@code hours} are read, when the next date has {@code next}
   * (null = the same hours again).
   */
  public static Reading reading(WorkHours.DayHours hours, WorkHours.DayHours next) {
    if (!overnight(hours)) {
      return Reading.SAME_DAY;
    }
    int end = minuteOf(hours.end());
    int start = minuteOf(hours.start());
    int nextStart = next != null && next.start() != null ? minuteOf(next.start()) : start;
    int cutoff = nextStart <= end ? end : end + (nextStart - end) / 2;
    cutoff = Math.min(cutoff, start);
    return new Reading(LocalTime.of(cutoff / 60, cutoff % 60));
  }

  /**
   * How the times of {@code employee}'s day {@code date} are read: the hours of that date and of
   * the next one ({@link WorkHours#forDay}). SAME_DAY without overnight hours.
   */
  public static Reading reading(HrSettings settings, Employee employee, LocalDate date) {
    if (date == null || !mayCrossMidnight(employee)) {
      return Reading.SAME_DAY;
    }
    WorkHours.DayHours hours = WorkHours.forDay(settings, employee, date);
    if (!overnight(hours)) {
      return Reading.SAME_DAY;
    }
    return reading(hours, WorkHours.forDay(settings, employee, date.plusDays(1)));
  }

  /**
   * The date a punch at {@code at} belongs to (S6.2): the previous date when its hours cross
   * midnight and {@code at} is before that day's morning cutoff, else the calendar date
   * (Asia/Kolkata). Needs no read: the employee and settings the caller already has.
   */
  public static LocalDate workDate(Instant at, HrSettings settings, Employee employee) {
    ZonedDateTime local = at.atZone(HrDateUtils.ZONE);
    LocalDate calendar = local.toLocalDate();
    if (!mayCrossMidnight(employee)) {
      return calendar;
    }
    LocalDate previous = calendar.minusDays(1);
    Reading reading = reading(settings, employee, previous);
    if (reading.overnight() && local.toLocalTime().isBefore(reading.nextMorningBefore())) {
      return previous;
    }
    return calendar;
  }

  /**
   * The instant of the {@code minute}th minute after the work date's midnight (Asia/Kolkata), as
   * {@link Reading#minutes} gives it.
   */
  public static Instant instantOf(LocalDate date, int minute) {
    return date.plusDays(minute / DAY_MINUTES).atStartOfDay(HrDateUtils.ZONE)
        .plusMinutes(minute % DAY_MINUTES).toInstant();
  }

  /**
   * When the day {@code date} with {@code hours} is over: its end, on the next morning when the
   * hours cross midnight; the next midnight when it has no end.
   */
  public static Instant dayOver(LocalDate date, WorkHours.DayHours hours) {
    if (hours == null || hours.end() == null) {
      return date.plusDays(1).atStartOfDay(HrDateUtils.ZONE).toInstant();
    }
    LocalDate endDate = overnight(hours) ? date.plusDays(1) : date;
    return endDate.atTime(hours.end()).atZone(HrDateUtils.ZONE).toInstant();
  }

  /**
   * The employee may have hours that cross midnight on some date: own hours that do, or any
   * shift change (shop hours never cross, S6.9). Lets callers skip the settings for everyone
   * else.
   */
  public static boolean mayCrossMidnight(Employee employee) {
    if (employee == null) {
      return false;
    }
    if (employee.getShiftChanges() != null && !employee.getShiftChanges().isEmpty()) {
      return true;
    }
    LocalTime start = HrDateUtils.parseTime(employee.getWorkStart());
    LocalTime end = HrDateUtils.parseTime(employee.getWorkEnd());
    return start != null && end != null && end.isBefore(start);
  }

  /** The in, out, in, out, … times of the sessions, oldest first (an open out is null). */
  static List<String> times(List<AttendanceSession> sessions) {
    List<String> times = new ArrayList<>(sessions.size() * 2);
    for (AttendanceSession s : sessions) {
      times.add(s != null ? s.getIn() : null);
      times.add(s != null ? s.getOut() : null);
    }
    return times;
  }

  /** Minutes since midnight of a clock time. */
  public static int minuteOf(LocalTime t) {
    return t.getHour() * 60 + t.getMinute();
  }
}
