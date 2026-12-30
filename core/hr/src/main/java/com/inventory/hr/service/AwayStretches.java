package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Away stretches of one employee-day (away-alerts L4.2). Pure: no repository, clock or Spring bean
 * ({@code AwayStretchesProperties}).
 *
 * <p>A stretch starts at a {@code LEFT} event made while checked in, and ends at the first of: the
 * next {@code RETURNED} event, the check-out that closes the session it started in, or the end of
 * that day (midnight, Asia/Kolkata; for hours that cross midnight their end on the next morning,
 * employee-shifts S6.4). A {@code LEFT} while already away and a {@code RETURNED}
 * without a stretch are ignored, so stretches never overlap. A stretch still running at {@code now}
 * is measured to {@code now}. A stretch counts when it lasts at least the shop's limit and, with
 * "only during work hours", overlaps the employee's work hours.
 *
 * <p>Away time is display only: it never changes worked minutes, half-day or pay (D6).
 */
public final class AwayStretches {

  private AwayStretches() {}

  /** One check-in session of the day; {@code out} null = still checked in. */
  public record Session(Instant in, Instant out) {}

  /** One geofence event; {@code id} identifies the LEFT a stretch starts at. */
  public record Event(String id, PresenceEventKind kind, Instant at) {}

  /** What ended a stretch. */
  public enum End {
    /** A RETURNED event. */
    RETURNED,
    /** The check-out of the session it started in. */
    CHECKED_OUT,
    /** The day ended without either: midnight, or a night shift's end (S6.4). */
    DAY_END,
    /** Still away: measured to now. */
    NOW
  }

  /**
   * @param leftId the {@link Event#id} of the LEFT it started at
   * @param from when the employee left
   * @param end the moment it is measured to (never before {@code from})
   * @param endedBy what {@code end} is
   */
  public record Stretch(String leftId, Instant from, Instant end, End endedBy) {

    /** Whole minutes away, rounded down. */
    public long minutes() {
      return Duration.between(from, end).toMinutes();
    }

    /** Still away now: no RETURNED, no check-out, and the day is not over. */
    public boolean open() {
      return endedBy == End.NOW;
    }

    /** HH:mm the employee left, Asia/Kolkata. */
    public String fromText() {
      return hhmm(from);
    }

    /** HH:mm they came back or checked out; null while still away or when the day ended. */
    public String toText() {
      return endedBy == End.RETURNED || endedBy == End.CHECKED_OUT ? hhmm(end) : null;
    }
  }

  /**
   * The rule a stretch must meet to count; the shop's Away alerts and the employee's hours.
   *
   * @param overnight the hours cross midnight: {@code workEnd} is on the next morning
   *     (employee-shifts S6, {@link WorkDates#overnight})
   */
  public record Rule(int awayAfterMinutes, boolean workHoursOnly, LocalTime workStart,
      LocalTime workEnd, boolean overnight) {

    /** A rule whose hours end on the day they start. */
    public Rule(int awayAfterMinutes, boolean workHoursOnly, LocalTime workStart,
        LocalTime workEnd) {
      this(awayAfterMinutes, workHoursOnly, workStart, workEnd, false);
    }
  }

  /**
   * Every stretch of {@code day}, oldest first.
   *
   * @param events the employee's events (any order; others than {@code day}'s are ignored)
   * @param sessions the employee's check-in sessions of {@code day} (any order)
   * @param now the time now; null = the day is over
   */
  public static List<Stretch> of(List<Event> events, List<Session> sessions, LocalDate day,
      Instant now) {
    return of(events, sessions, day, now, null);
  }

  /**
   * {@link #of(List, List, LocalDate, Instant)} where the day ends at {@code until} instead of
   * midnight: the work end on the next morning for hours that cross midnight (employee-shifts
   * S6.4, {@link #dayEnd}). null (or before midnight) = midnight.
   */
  public static List<Stretch> of(List<Event> events, List<Session> sessions, LocalDate day,
      Instant now, Instant until) {
    Instant dayStart = day.atStartOfDay(HrDateUtils.ZONE).toInstant();
    Instant midnight = day.plusDays(1).atStartOfDay(HrDateUtils.ZONE).toInstant();
    Instant dayEnd = until == null || until.isBefore(midnight) ? midnight : until;
    List<Event> sorted = new ArrayList<>();
    if (events != null) {
      events.stream().filter(Objects::nonNull)
          .filter(e -> e.at() != null && e.kind() != null)
          .filter(e -> !e.at().isBefore(dayStart) && e.at().isBefore(dayEnd))
          .forEach(sorted::add);
    }
    sorted.sort(Comparator.comparing(Event::at)
        .thenComparing(e -> e.id() == null ? "" : e.id()));
    List<Session> sess = new ArrayList<>();
    if (sessions != null) {
      sessions.stream().filter(Objects::nonNull).filter(s -> s.in() != null).forEach(sess::add);
    }
    sess.sort(Comparator.comparing(Session::in));

    List<Stretch> out = new ArrayList<>();
    Event left = null;
    Instant limit = null;
    End limitKind = null;
    for (Event e : sorted) {
      if (left != null) {
        if (!e.at().isBefore(limit)) {
          // the stretch ended (check-out or midnight) before this event
          out.add(new Stretch(left.id(), left.at(), limit, limitKind));
          left = null;
        } else if (e.kind() == PresenceEventKind.RETURNED) {
          out.add(new Stretch(left.id(), left.at(), e.at(), End.RETURNED));
          left = null;
          continue;
        } else {
          // a LEFT while already away is the same stretch
          continue;
        }
      }
      if (e.kind() != PresenceEventKind.LEFT) {
        continue;
      }
      Session session = sessionAt(sess, e.at());
      if (session == null) {
        // not checked in: nothing is watched (L6.1)
        continue;
      }
      left = e;
      boolean checkedOut = session.out() != null && session.out().isBefore(dayEnd);
      limit = checkedOut ? session.out() : dayEnd;
      limitKind = checkedOut ? End.CHECKED_OUT : End.DAY_END;
    }
    if (left != null) {
      if (now != null && now.isBefore(limit)) {
        Instant end = now.isBefore(left.at()) ? left.at() : now;
        out.add(new Stretch(left.id(), left.at(), end, End.NOW));
      } else {
        out.add(new Stretch(left.id(), left.at(), limit, limitKind));
      }
    }
    return out;
  }

  /** The stretches of {@link #of} that count under {@code rule}, oldest first. */
  public static List<Stretch> counting(List<Event> events, List<Session> sessions, LocalDate day,
      Instant now, Rule rule) {
    List<Stretch> all = of(events, sessions, day, now, dayEnd(day, rule));
    List<Stretch> counting = new ArrayList<>(all.size());
    for (Stretch s : all) {
      if (counts(s, day, rule)) {
        counting.add(s);
      }
    }
    return counting;
  }

  /**
   * At least {@code awayAfterMinutes} long and, with {@code workHoursOnly}, overlapping the work
   * hours of {@code day} (unknown hours = always overlapping).
   */
  public static boolean counts(Stretch s, LocalDate day, Rule rule) {
    if (Duration.between(s.from(), s.end()).compareTo(
        Duration.ofMinutes(rule.awayAfterMinutes())) < 0) {
      return false;
    }
    if (!rule.workHoursOnly() || rule.workStart() == null || rule.workEnd() == null) {
      return true;
    }
    Instant ws = day.atTime(rule.workStart()).atZone(HrDateUtils.ZONE).toInstant();
    // hours that cross midnight end on the next morning (employee-shifts S6.3)
    LocalDate endDay = rule.overnight() ? day.plusDays(1) : day;
    Instant we = endDay.atTime(rule.workEnd()).atZone(HrDateUtils.ZONE).toInstant();
    return s.from().isBefore(we) && s.end().isAfter(ws);
  }

  /**
   * When an away stretch of {@code day} ends at the latest without a return or check-out:
   * midnight, or for hours that cross midnight their end on the next morning (employee-shifts
   * S6.4).
   */
  public static Instant dayEnd(LocalDate day, Rule rule) {
    if (rule != null && rule.overnight()) {
      return day.plusDays(1).atTime(rule.workEnd()).atZone(HrDateUtils.ZONE).toInstant();
    }
    return day.plusDays(1).atStartOfDay(HrDateUtils.ZONE).toInstant();
  }

  /** Σ whole minutes of the stretches; null when there are none. */
  public static Integer totalMinutes(List<Stretch> stretches) {
    if (stretches == null || stretches.isEmpty()) {
      return null;
    }
    long total = 0;
    for (Stretch s : stretches) {
      total += s.minutes();
    }
    return (int) Math.min(Integer.MAX_VALUE, total);
  }

  /**
   * The session containing {@code at}: checked in at or before it and not yet checked out. A
   * punch at the same instant as the event counts as made before it.
   */
  static Session sessionAt(List<Session> sorted, Instant at) {
    Session match = null;
    for (Session s : sorted) {
      if (!s.in().isAfter(at) && (s.out() == null || at.isBefore(s.out()))) {
        match = s;
      }
    }
    return match;
  }

  /** Whether the employee was checked in at {@code at}, by the day's punches. */
  public static boolean checkedInAt(List<Punch> dayPunches, Instant at) {
    return sessionAt(sessionsOfPunches(dayPunches), at) != null;
  }

  /**
   * The day's punches paired in order, like {@link PunchDayDeriver}: 1st–2nd, 3rd–4th, …; with an
   * odd count the last session is open.
   */
  public static List<Session> sessionsOfPunches(List<Punch> punches) {
    List<Instant> times = new ArrayList<>();
    if (punches != null) {
      List<Punch> sorted = new ArrayList<>();
      punches.stream().filter(Objects::nonNull).filter(p -> p.getAt() != null)
          .forEach(sorted::add);
      sorted.sort(Comparator.comparing(Punch::getAt)
          .thenComparing(p -> p.getId() == null ? "" : p.getId()));
      sorted.forEach(p -> times.add(p.getAt()));
    }
    return sessionsOfTimes(times);
  }

  /** Sorted punch times paired in order. */
  public static List<Session> sessionsOfTimes(List<Instant> sortedTimes) {
    List<Session> sessions = new ArrayList<>((sortedTimes.size() + 1) / 2);
    for (int i = 0; i < sortedTimes.size(); i += 2) {
      sessions.add(new Session(sortedTimes.get(i),
          i + 1 < sortedTimes.size() ? sortedTimes.get(i + 1) : null));
    }
    return sessions;
  }

  /**
   * Sessions from a stored day's {@code HH:mm} sessions (the month register, which reads no
   * punches). A check-out minute is taken to its last second, so an event in the same minute as
   * the check-out is still inside the session.
   */
  public static List<Session> sessionsOfDay(List<AttendanceSession> sessions, LocalDate day) {
    return sessionsOfDay(sessions, day, WorkDates.Reading.SAME_DAY);
  }

  /**
   * {@link #sessionsOfDay(List, LocalDate)} with the times read by {@code reading}: after
   * midnight on the next morning for hours that cross it (employee-shifts S6.3).
   */
  public static List<Session> sessionsOfDay(List<AttendanceSession> sessions, LocalDate day,
      WorkDates.Reading reading) {
    List<Session> out = new ArrayList<>();
    if (sessions == null) {
      return out;
    }
    Integer[] m = reading.sessionMinutes(sessions);
    for (int i = 0; i < sessions.size(); i++) {
      Integer in = m[2 * i];
      if (in == null) {
        continue;
      }
      Integer o = m[2 * i + 1];
      out.add(new Session(WorkDates.instantOf(day, in),
          o == null ? null : WorkDates.instantOf(day, o).plusSeconds(59)));
    }
    return out;
  }

  private static String hhmm(Instant at) {
    return PunchDayDeriver.hhmm(at);
  }
}
