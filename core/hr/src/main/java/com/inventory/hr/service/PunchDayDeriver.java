package com.inventory.hr.service;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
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
 *   <li>Punches are taken in time order (input order does not matter); a punch less than 5
 *       minutes after the previous <em>counted</em> punch is a duplicate (R4.2), so consecutive
 *       counted punches are always at least 5 minutes apart.
 *   <li>Directions come from the order of the counted punches (R13.1): 1st, 3rd, … IN; 2nd, 4th,
 *       … OUT. The stored {@code direction} is ignored, so days stored when every later punch was
 *       OUT derive the same way as new ones.
 *   <li>Sessions pair the counted punches in order: {@code [p1, p2], [p3, p4], …}; with an odd
 *       count the last session is open. In-time = first counted punch, out-time = the last
 *       check-out (null before the first one), both {@code HH:mm} in Asia/Kolkata.
 *   <li>{@code workedMinutes} = Σ complete sessions, before the break rule ({@link DaySessions}).
 *   <li>{@code punchCount} = number of counted punches. It never goes down when punches are added
 *       (keeping the earliest punch of each 5-minute run is the largest such set), which is what
 *       the derived-write race guard relies on (design D4).
 *   <li>{@code primarySource} = the source of the earliest counted punch (R8.1–R8.2): a day with
 *       both My HR and Attendance app punches shows the icon of whichever counted first.
 * </ul>
 */
public final class PunchDayDeriver {

  /** R4.2: a punch closer than this to the previous counted punch is a duplicate. */
  public static final Duration DUPLICATE_WINDOW = Duration.ofMinutes(5);

  private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

  private PunchDayDeriver() {}

  /**
   * @param counted counted punches, oldest first
   * @param inTime HH:mm of the first counted punch; null when none
   * @param outTime HH:mm of the last check-out (the last even-numbered counted punch); null when
   *     fewer than two
   * @param workedMinutes Σ complete sessions, before the break rule; null when none is complete
   * @param missingCheckOut an odd number of counted punches and the day is over (see {@link
   *     #isMissingCheckOut})
   * @param primarySource source of the earliest counted punch (R8.2: the day's icon); null when
   *     there is no counted punch
   * @param sessions the counted punches paired in order; the last one is open when the count is
   *     odd
   */
  public record Derived(List<Punch> counted, String inTime, String outTime, Integer workedMinutes,
      int punchCount, boolean missingCheckOut, PunchSource primarySource,
      List<AttendanceSession> sessions) {

    public boolean isEmpty() {
      return counted.isEmpty();
    }

    /** The direction the next new punch gets: IN with an even count (0 included), else OUT. */
    public PunchDirection nextDirection() {
      return directionAt(counted.size());
    }

    /**
     * The direction of one of the day's punches by order: a counted punch by its position, a
     * duplicate the direction of the counted punch it repeats. A punch is matched by identity,
     * else by id, else by dedupe key; one not in the day is IN.
     */
    public PunchDirection directionOf(Punch punch) {
      for (int i = 0; i < counted.size(); i++) {
        if (same(counted.get(i), punch)) {
          return directionAt(i);
        }
      }
      if (punch == null || punch.getAt() == null) {
        return PunchDirection.IN;
      }
      for (int i = counted.size() - 1; i >= 0; i--) {
        if (!counted.get(i).getAt().isAfter(punch.getAt())) {
          return directionAt(i);
        }
      }
      return PunchDirection.IN;
    }

    /**
     * R8.4, R8.7: the flags of the counted punches only; a flag that appears only on a duplicate
     * punch is not shown on the day.
     */
    public Set<PunchFlag> countedFlags() {
      Set<PunchFlag> flags = EnumSet.noneOf(PunchFlag.class);
      for (Punch p : counted) {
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
    List<Punch> sorted = new ArrayList<>();
    if (punches != null) {
      punches.stream().filter(Objects::nonNull).filter(p -> p.getAt() != null)
          .forEach(sorted::add);
    }
    // id breaks ties so equal times give the same counted punch whatever the input order
    sorted.sort(Comparator.comparing(Punch::getAt)
        .thenComparing(p -> p.getId() == null ? "" : p.getId()));
    List<Punch> counted = new ArrayList<>();
    Instant lastCounted = null;
    for (Punch p : sorted) {
      if (lastCounted == null
          || Duration.between(lastCounted, p.getAt()).compareTo(DUPLICATE_WINDOW) >= 0) {
        counted.add(p);
        lastCounted = p.getAt();
      }
    }
    List<AttendanceSession> sessions = new ArrayList<>((counted.size() + 1) / 2);
    for (int i = 0; i < counted.size(); i += 2) {
      sessions.add(new AttendanceSession(hhmm(counted.get(i).getAt()),
          i + 1 < counted.size() ? hhmm(counted.get(i + 1).getAt()) : null));
    }
    String in = DaySessions.firstIn(sessions);
    String out = DaySessions.lastOut(sessions);
    Integer worked = DaySessions.completeMinutes(sessions);
    PunchSource primary = counted.isEmpty() ? null : counted.get(0).getSource();
    return new Derived(List.copyOf(counted), in, out, worked, counted.size(),
        isMissingCheckOut(counted.size(), date, today, now, workEnd), primary,
        List.copyOf(sessions));
  }

  /**
   * The direction a new punch is stored with (R13.1): its place among the day's counted punches
   * once it is added, so a late offline punch that lands before others still gets the direction
   * of its position; a duplicate gets the direction of the punch it repeats.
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
   * R4.4, R13.4: an odd number of counted punches (the last session has no check-out), and the
   * day is over (a past date) or it is today at or after the work end time.
   */
  public static boolean isMissingCheckOut(Integer punchCount, LocalDate date, LocalDate today,
      LocalTime now, LocalTime workEnd) {
    if (punchCount == null || punchCount % 2 == 0 || date == null || today == null) {
      return false;
    }
    if (date.isBefore(today)) {
      return true;
    }
    return date.equals(today) && workEnd != null && now != null && !now.isBefore(workEnd);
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
