// Feature: hr-attendance-capture, Property 1: in = first punch, out = last check-out, every punch counts, input order irrelevant
// Feature: HR-module, Property 17: Day source and chips come from the day's punches
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Punches of one employee-day derive the same day whatever order they come in (design Testing,
 * {@code PunchDayDeriverProperties}): every punch with a time counts however close it is to the
 * one before (team-app-fixes R13.1), in-time is the first punch, out-time the last check-out
 * (R13.2), directions alternate IN, OUT, … by position, and adding a punch raises {@code
 * punchCount} by exactly one (the race guard's premise).
 *
 * <p>HR-module Property 17 (R8.1–R8.4): for any shuffled list of punches with random My HR /
 * Attendance app sources, flags and times, {@code primarySource} is the source of the earliest
 * punch and {@code flags} is exactly the union of the punches' flags.
 *
 * <p><b>Validates: Requirements 4.1, 4.4, 8.1, 8.2, 8.3, 8.4</b>
 */
class PunchDayDeriverProperties {

  private static final LocalDate DAY = LocalDate.of(2025, 4, 8);
  private static final Instant START = DAY.atStartOfDay(HrDateUtils.ZONE).toInstant();
  private static final Comparator<Punch> BY_TIME_THEN_ID =
      Comparator.comparing(Punch::getAt).thenComparing(Punch::getId);

  @Provide
  Arbitrary<List<Integer>> secondsOfDay() {
    // clustered times (0–2 h) make punches seconds or minutes apart common; 0–20 punches
    return Arbitraries.integers().between(0, 2 * 3600).list().ofMaxSize(20);
  }

  private static List<Punch> punches(List<Integer> seconds) {
    List<Punch> list = new ArrayList<>();
    for (int i = 0; i < seconds.size(); i++) {
      Punch p = new Punch();
      p.setId("p" + i);
      p.setAt(START.plusSeconds(seconds.get(i)));
      p.setLocalDate(HrDateUtils.format(DAY));
      list.add(p);
    }
    return list;
  }

  private static PunchDayDeriver.Derived derive(List<Punch> punches) {
    return PunchDayDeriver.derive(punches, DAY, DAY.plusDays(1), LocalTime.NOON,
        LocalTime.of(21, 0));
  }

  @Property(tries = 200)
  void everyPunchCountsAndInAndOutAreTheFirstPunchAndTheLastCheckOut(
      @ForAll("secondsOfDay") List<Integer> seconds) {
    List<Punch> punches = punches(seconds);
    PunchDayDeriver.Derived d = derive(punches);
    List<Punch> sorted = new ArrayList<>(punches);
    sorted.sort(BY_TIME_THEN_ID);

    assertEquals(punches.size(), d.punchCount(), "no punch is dropped");
    assertEquals(sorted, d.punches());
    if (punches.isEmpty()) {
      assertNull(d.inTime());
      return;
    }
    assertEquals(PunchDayDeriver.hhmm(sorted.get(0).getAt()), d.inTime());
    if (sorted.size() == 1) {
      assertNull(d.outTime());
    } else {
      // the last check-out: the last even-numbered punch (team-app-fixes R13.2)
      int lastOut = sorted.size() % 2 == 0 ? sorted.size() - 1 : sorted.size() - 2;
      assertEquals(PunchDayDeriver.hhmm(sorted.get(lastOut).getAt()), d.outTime());
    }
    assertEquals(sorted.size() % 2 == 1, d.missingCheckOut(), "odd count on a past day");
    assertEquals((sorted.size() + 1) / 2, d.sessions().size());
  }

  @Property(tries = 200)
  void directionsAlternateByPosition(@ForAll("secondsOfDay") List<Integer> seconds) {
    List<Punch> punches = punches(seconds);
    PunchDayDeriver.Derived d = derive(punches);
    List<Punch> sorted = new ArrayList<>(punches);
    sorted.sort(BY_TIME_THEN_ID);

    for (int i = 0; i < sorted.size(); i++) {
      assertEquals(i % 2 == 0 ? PunchDirection.IN : PunchDirection.OUT,
          d.directionOf(sorted.get(i)), "punch " + i);
    }
    assertEquals(sorted.size() % 2 == 0 ? PunchDirection.IN : PunchDirection.OUT,
        d.nextDirection());
  }

  @Property(tries = 200)
  void theOrderOfTheInputDoesNotMatter(@ForAll("secondsOfDay") List<Integer> seconds,
      @ForAll long seed) {
    List<Punch> punches = punches(seconds);
    List<Punch> shuffled = new ArrayList<>(punches);
    Collections.shuffle(shuffled, new Random(seed));

    PunchDayDeriver.Derived a = derive(punches);
    PunchDayDeriver.Derived b = derive(shuffled);

    assertEquals(a.inTime(), b.inTime());
    assertEquals(a.outTime(), b.outTime());
    assertEquals(a.punchCount(), b.punchCount());
    assertEquals(a.workedMinutes(), b.workedMinutes());
    assertEquals(a.sessions(), b.sessions());
    assertEquals(a.punches().stream().map(Punch::getId).toList(),
        b.punches().stream().map(Punch::getId).toList());
  }

  @Property(tries = 200)
  void addingAPunchRaisesThePunchCountByOne(@ForAll("secondsOfDay") List<Integer> seconds,
      @ForAll("extra") int extra) {
    int before = derive(punches(seconds)).punchCount();
    List<Integer> more = new ArrayList<>(seconds);
    more.add(extra);

    assertEquals(before + 1, derive(punches(more)).punchCount());
  }

  // ---- HR-module Property 17: day source and chips come from the day's punches -------------

  @Property(tries = 300)
  void thePrimarySourceIsTheEarliestPunchesAndFlagsAreTheUnionOverEveryPunch(
      @ForAll("secondsOfDay") List<Integer> seconds, @ForAll long seed) {
    Random random = new Random(seed);
    List<Punch> punches = punches(seconds);
    for (Punch p : punches) {
      p.setSource(random.nextBoolean() ? PunchSource.SELF : PunchSource.BIOMETRIC_APP);
      List<PunchFlag> flags = new ArrayList<>();
      for (PunchFlag f : PunchFlag.values()) {
        if (random.nextInt(3) == 0) {
          flags.add(f);
        }
      }
      p.setFlags(flags);
    }
    List<Punch> shuffled = new ArrayList<>(punches);
    Collections.shuffle(shuffled, new Random(seed + 1));

    PunchDayDeriver.Derived d = derive(shuffled);

    if (punches.isEmpty()) {
      assertNull(d.primarySource());
      assertTrue(d.flags().isEmpty());
      return;
    }
    // R8.1–R8.2: the icon is the source of the earliest punch, whatever came later
    Punch earliest = punches.stream().min(BY_TIME_THEN_ID).orElseThrow();
    assertEquals(earliest.getSource(), d.primarySource());
    // R8.4: a flag is on the day iff some punch carries it
    Set<PunchFlag> expected = EnumSet.noneOf(PunchFlag.class);
    for (Punch p : punches) {
      expected.addAll(p.getFlags());
    }
    assertEquals(expected, d.flags());
  }

  @Provide
  Arbitrary<Integer> extra() {
    return Arbitraries.integers().between(0, 2 * 3600);
  }
}
