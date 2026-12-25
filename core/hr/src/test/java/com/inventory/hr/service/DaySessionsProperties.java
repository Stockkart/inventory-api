// Feature: team-app-fixes, Property W3-1: sessions and the break rule never invent time
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Worked minutes from sessions (team-app-fixes R13.3–R13.4) and the break rule (R14.2–R14.3), on
 * random days, and the deriver's sessions from random punches (R13.1–R13.2):
 *
 * <ul>
 *   <li>0 ≤ worked ≤ Σ complete sessions ≤ last time − first time;
 *   <li>the break takes off at most its length, nothing when an OUT → IN gap overlaps it, and
 *       nothing without a break;
 *   <li>"late from break" needs a check-out inside the window;
 *   <li>derived sessions pair the counted punches in order, directions alternate, and Σ sessions
 *       ≤ last − first counted punch;
 *   <li>a day of one or two counted punches (all a day could hold before sessions) derives
 *       exactly as before, and reading it back as stored before sessions gives the same hours.
 * </ul>
 */
class DaySessionsProperties {

  private static final LocalDate DAY = LocalDate.of(2025, 4, 8);
  private static final Instant START = DAY.atStartOfDay(HrDateUtils.ZONE).toInstant();

  /** Strictly increasing minutes of the day, 0–12 of them, paired into sessions. */
  @Provide
  Arbitrary<List<AttendanceSession>> sessions() {
    return Arbitraries.integers().between(0, 24 * 60 - 1).set().ofMaxSize(12).map(set -> {
      List<Integer> minutes = new ArrayList<>(new TreeSet<>(set));
      List<AttendanceSession> list = new ArrayList<>();
      for (int i = 0; i < minutes.size(); i += 2) {
        list.add(new AttendanceSession(hm(minutes.get(i)),
            i + 1 < minutes.size() ? hm(minutes.get(i + 1)) : null));
      }
      return list;
    });
  }

  @Provide
  Arbitrary<DaySessions.BreakRule> rules() {
    Arbitrary<DaySessions.BreakRule> some = Combinators.combine(
        Arbitraries.integers().between(0, 20 * 60), Arbitraries.integers().between(5, 180),
        Arbitraries.integers().between(0, 60))
        .as((start, minutes, buffer) -> DaySessions.BreakRule.of(
            LocalTime.of(start / 60, start % 60), minutes, buffer));
    return some.injectNull(0.3);
  }

  @Property(tries = 500)
  void workedIsNeverNegativeNorMoreThanTheSessionsNorTheSpan(
      @ForAll("sessions") List<AttendanceSession> sessions,
      @ForAll("rules") DaySessions.BreakRule rule) {
    DaySessions.Worked w = DaySessions.worked(sessions, rule);
    Integer complete = DaySessions.completeMinutes(sessions);

    assertEquals(complete == null, w.workedMinutes() == null);
    if (complete == null) {
      return;
    }
    assertTrue(w.workedMinutes() >= 0);
    assertTrue(w.workedMinutes() <= complete);
    assertEquals(complete - w.breakDeductedMinutes(), w.workedMinutes());
    LocalTime first = HrDateUtils.parseTime(sessions.get(0).getIn());
    LocalTime last = HrDateUtils.parseTime(DaySessions.lastOut(sessions));
    assertTrue(complete <= Duration.between(first, last).toMinutes(), "Σ sessions ≤ span");
  }

  @Property(tries = 500)
  void theBreakTakesOffAtMostItsLengthAndNothingWhenTaken(
      @ForAll("sessions") List<AttendanceSession> sessions,
      @ForAll("rules") DaySessions.BreakRule rule) {
    DaySessions.Worked w = DaySessions.worked(sessions, rule);

    if (rule == null) {
      assertEquals(0, w.breakDeductedMinutes());
      assertTrue(!w.lateFromBreak());
      return;
    }
    assertTrue(w.breakDeductedMinutes() <= rule.minutes());
    boolean taken = false;
    boolean outInside = false;
    for (int i = 0; i + 1 < sessions.size(); i++) {
      LocalTime out = HrDateUtils.parseTime(sessions.get(i).getOut());
      LocalTime in = HrDateUtils.parseTime(sessions.get(i + 1).getIn());
      if (out.isBefore(rule.end()) && in.isAfter(rule.start())) {
        taken = true;
      }
      if (!out.isBefore(rule.start()) && !out.isAfter(rule.end())) {
        outInside = true;
      }
    }
    if (taken) {
      assertEquals(0, w.breakDeductedMinutes());
    }
    if (w.lateFromBreak()) {
      assertTrue(outInside, "late from break needs a check-out inside the break");
    }
  }

  // ---- the deriver -------------------------------------------------------------------------

  @Provide
  Arbitrary<List<Integer>> secondsOfDay() {
    // the whole day (minus the last hour so no session wraps), clustered duplicates included
    return Arbitraries.integers().between(0, 23 * 3600).list().ofMaxSize(16);
  }

  private static List<Punch> punches(List<Integer> seconds) {
    List<Punch> list = new ArrayList<>();
    for (int i = 0; i < seconds.size(); i++) {
      Punch p = new Punch();
      p.setId("p" + i);
      p.setAt(START.plusSeconds(seconds.get(i)));
      p.setLocalDate(HrDateUtils.format(DAY));
      // what the old rule stored: IN for the first punch, OUT for every later one
      p.setDirection(i == 0 ? PunchDirection.IN : PunchDirection.OUT);
      list.add(p);
    }
    return list;
  }

  private static PunchDayDeriver.Derived derive(List<Punch> punches) {
    return PunchDayDeriver.derive(punches, DAY, DAY.plusDays(1), LocalTime.NOON,
        LocalTime.of(21, 0));
  }

  @Property(tries = 300)
  void derivedSessionsPairTheCountedPunchesInOrder(@ForAll("secondsOfDay") List<Integer> seconds) {
    PunchDayDeriver.Derived d = derive(punches(seconds));
    List<Punch> counted = d.counted();

    assertEquals((counted.size() + 1) / 2, d.sessions().size());
    for (int i = 0; i < counted.size(); i++) {
      AttendanceSession s = d.sessions().get(i / 2);
      String time = PunchDayDeriver.hhmm(counted.get(i).getAt());
      assertEquals(time, i % 2 == 0 ? s.getIn() : s.getOut());
      assertEquals(i % 2 == 0 ? PunchDirection.IN : PunchDirection.OUT,
          d.directionOf(counted.get(i)), "directions by order, not as stored");
    }
    assertEquals(counted.size() % 2 == 0 ? PunchDirection.IN : PunchDirection.OUT,
        d.nextDirection());
    assertEquals(counted.size() % 2 == 1, d.missingCheckOut());
    if (d.workedMinutes() != null) {
      assertTrue(d.workedMinutes() >= 0);
      LocalTime first = HrDateUtils.parseTime(d.inTime());
      LocalTime last = HrDateUtils.parseTime(
          PunchDayDeriver.hhmm(counted.get(counted.size() - 1).getAt()));
      assertTrue(d.workedMinutes() <= Duration.between(first, last).toMinutes(),
          "Σ sessions ≤ last − first");
    }
  }

  @Property(tries = 300)
  void aDayOfAtMostTwoCountedPunchesDerivesAsBefore(
      @ForAll("secondsOfDay") List<Integer> seconds, @ForAll("rules") DaySessions.BreakRule rule) {
    PunchDayDeriver.Derived d = derive(punches(seconds));
    if (d.punchCount() > 2) {
      return;
    }
    List<Punch> counted = d.counted();
    String oldIn = counted.isEmpty() ? null : PunchDayDeriver.hhmm(counted.get(0).getAt());
    String oldOut = counted.size() < 2 ? null
        : PunchDayDeriver.hhmm(counted.get(counted.size() - 1).getAt());

    assertEquals(oldIn, d.inTime());
    assertEquals(oldOut, d.outTime());
    assertEquals(DayStatusResolver.workedMinutes(oldIn, oldOut), d.workedMinutes());
    assertEquals(counted.size() == 1, d.missingCheckOut(), "one punch on a past day, as before");

    // the same day stored before sessions existed reads back to the same hours
    AttendanceDay old = new AttendanceDay();
    old.setInTime(oldIn);
    old.setOutTime(oldOut);
    AttendanceDay now = new AttendanceDay();
    now.setInTime(d.inTime());
    now.setOutTime(d.outTime());
    now.setSessions(d.sessions());
    assertEquals(DaySessions.worked(DaySessions.of(old), rule),
        DaySessions.worked(DaySessions.of(now), rule));
  }

  private static String hm(int minuteOfDay) {
    return String.format("%02d:%02d", minuteOfDay / 60, minuteOfDay % 60);
  }
}
