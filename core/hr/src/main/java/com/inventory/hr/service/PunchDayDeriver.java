package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Punches of one employee-day → what the day shows (R4.1–R4.4; team-app-fixes R13). Pure: no
 * repository, clock or Spring bean ({@code PunchDayDeriverProperties}).
 *
 * <ul>
 *   <li>Every punch with a time counts, however close to the one before (team-app-fixes R13.1).
 *       Punches are taken in time order (input order does not matter). A resend of the same punch
 *       is not a second punch: its dedupe key is unique, so it is stored once.
 *   <li>Directions come from the order of the punches (R13.1): 1st, 3rd, … IN; 2nd, 4th, … OUT.
 *       The stored {@code direction} is ignored, so days stored when every later punch was OUT
 *       derive the same way as new ones.
 *   <li>Sessions pair the punches in order: {@code [p1, p2], [p3, p4], …}; with an odd count the
 *       last session is open. In-time = first punch, out-time = the last check-out (null before
 *       the first one), both {@code HH:mm} in Asia/Kolkata.
 *   <li>{@code workedMinutes} = Σ complete sessions, before the break rule ({@link DaySessions}).
 *   <li>{@code punchCount} = number of punches. It never goes down when punches are added, which
 *       the derived-write race guard relies on (design D4).
 *   <li>{@code primarySource} = the source of the earliest punch (R8.1–R8.2): a day with both My
 *       HR and Attendance app punches shows the icon of whichever came first.
 * </ul>
 */
public final class PunchDayDeriver {

  private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

  private PunchDayDeriver() {}

  /**
   * @param punches the day's punches with a time, oldest first
   * @param inTime HH:mm of the first punch; null when none
   * @param outTime HH:mm of the last check-out (the last even-numbered punch); null when fewer
   *     than two
   * @param workedMinutes Σ complete sessions, before the break rule; null when none is complete
   * @param missingCheckOut an odd number of punches and the day is over (see {@link
   *     #isMissingCheckOut})
   * @param primarySource source of the earliest punch (R8.2: the day's icon); null when there is
   *     no punch
   * @param sessions the punches paired in order; the last one is open when the count is odd
   */
  public record Derived(List<Punch> punches, String inTime, String outTime, Integer workedMinutes,
      int punchCount, boolean missingCheckOut, PunchSource primarySource,
      List<AttendanceSession> sessions) {

    public boolean isEmpty() {
      return punches.isEmpty();
    }

    /** The direction the next new punch gets: IN with an even count (0 included), else OUT. */
    public PunchDirection nextDirection() {
      return directionAt(punches.size());
    }

    /**
     * The direction of one of the day's punches by its position. A punch is matched by identity,
     * else by id, else by dedupe key; one not in the day (no time, or another day) is IN.
     */
    public PunchDirection directionOf(Punch punch) {
      for (int i = 0; i < punches.size(); i++) {
        if (same(punches.get(i), punch)) {
          return directionAt(i);
        }
      }
      return PunchDirection.IN;
    }

    /** R8.4: the union of the flags of the day's punches. */
    public Set<PunchFlag> flags() {
      Set<PunchFlag> flags = EnumSet.noneOf(PunchFlag.class);
      for (Punch p : punches) {
        if (p.getFlags() != null) {
          flags.addAll(p.getFlags());
        }
      }
      return flags;
    }
  }

  /**
   * @param punches the employee's punches of {@code date} (any order; nulls and punches without
   *     a time are ignored)
   * @param date the day, Asia/Kolkata
   * @param today today, Asia/Kolkata
   * @param now the time now, Asia/Kolkata
   * @param workEnd the employee's (else the shop's) work end; null = only a past day misses
   */
  public static Derived derive(List<Punch> punches, LocalDate date, LocalDate today,
      LocalTime now, LocalTime workEnd) {
    return derive(punches, date, today, now, workEnd, WorkDates.Reading.SAME_DAY);
  }

  /**
   * {@link #derive} for a day whose times are read by {@code reading} (employee-shifts S6.3):
   * with hours that cross midnight the worked minutes run across it, and the day is over at the
   * work end on the next morning (S6.4).
   */
  public static Derived derive(List<Punch> punches, LocalDate date, LocalDate today,
      LocalTime now, LocalTime workEnd, WorkDates.Reading reading) {
    List<Punch> sorted = new ArrayList<>();
    if (punches != null) {
      punches.stream().filter(Objects::nonNull).filter(p -> p.getAt() != null)
          .forEach(sorted::add);
    }
    // id breaks ties so equal times give the same order whatever the input order
    sorted.sort(Comparator.comparing(Punch::getAt)
        .thenComparing(p -> p.getId() == null ? "" : p.getId()));
    List<AttendanceSession> sessions = new ArrayList<>((sorted.size() + 1) / 2);
    for (int i = 0; i < sorted.size(); i += 2) {
      sessions.add(new AttendanceSession(hhmm(sorted.get(i).getAt()),
          i + 1 < sorted.size() ? hhmm(sorted.get(i + 1).getAt()) : null));
    }
    String in = DaySessions.firstIn(sessions);
    String out = DaySessions.lastOut(sessions);
    Integer worked = DaySessions.completeMinutes(sessions, reading);
    PunchSource primary = sorted.isEmpty() ? null : sorted.get(0).getSource();
    return new Derived(List.copyOf(sorted), in, out, worked, sorted.size(),
        isMissingCheckOut(sorted.size(), date, today, now, workEnd, reading.overnight()),
        primary, List.copyOf(sessions));
  }

  /**
   * The direction a new punch is stored with (R13.1): its place among the day's punches once it
   * is added, so a late offline punch that lands before others still gets the direction of its
   * position.
   *
   * @param existing the day's stored punches (any order)
   * @param candidate the new punch; needs {@code at}
   */
  public static PunchDirection directionFor(List<Punch> existing, Punch candidate) {
    List<Punch> all = new ArrayList<>(existing != null ? existing : List.of());
    all.add(candidate);
    return derive(all, null, null, null, null).directionOf(candidate);
  }

  /**
   * R4.4, R13.4: an odd number of punches (the last session has no check-out), and the day is
   * over (a past date) or it is today at or after the work end time.
   */
  public static boolean isMissingCheckOut(Integer punchCount, LocalDate date, LocalDate today,
      LocalTime now, LocalTime workEnd) {
    return isMissingCheckOut(punchCount, date, today, now, workEnd, false);
  }

  /**
   * {@link #isMissingCheckOut} where the work end is on the next morning when {@code
   * endsNextDay} (hours that cross midnight, employee-shifts S6.4): the day of 30 Dec with
   * 22:00–06:00 is over at 06:00 on 31 Dec, not at midnight.
   */
  public static boolean isMissingCheckOut(Integer punchCount, LocalDate date, LocalDate today,
      LocalTime now, LocalTime workEnd, boolean endsNextDay) {
    if (punchCount == null || punchCount % 2 == 0 || date == null || today == null) {
      return false;
    }
    LocalDate endDate = endsNextDay && workEnd != null ? date.plusDays(1) : date;
    if (endDate.isBefore(today)) {
      return true;
    }
    return endDate.equals(today) && workEnd != null && now != null && !now.isBefore(workEnd);
  }

  private static PunchDirection directionAt(int index) {
    return index % 2 == 0 ? PunchDirection.IN : PunchDirection.OUT;
  }

  private static boolean same(Punch a, Punch b) {
    if (a == b) {
      return true;
    }
    if (a == null || b == null) {
      return false;
    }
    if (a.getId() != null && b.getId() != null) {
      return a.getId().equals(b.getId());
    }
    return a.getDedupeKey() != null && a.getDedupeKey().equals(b.getDedupeKey());
  }

  static String hhmm(Instant at) {
    return at.atZone(HrDateUtils.ZONE).toLocalTime().format(HH_MM);
  }
}
