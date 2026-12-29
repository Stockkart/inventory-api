// Feature: away-alerts, Property: away stretches never overlap, never pass a check-out, and a
// stretch shorter than the limit never counts
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** {@link AwayStretches} over random days of punches and geofence events (away-alerts L4.2). */
class AwayStretchesProperties {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 29);
  private static final Instant START = DAY.atStartOfDay(HrDateUtils.ZONE).toInstant();
  private static final Instant END = DAY.plusDays(1).atStartOfDay(HrDateUtils.ZONE).toInstant();

  /** Seconds of the day for the punches; 0–8 punches, sorted later. */
  @Provide
  Arbitrary<List<Integer>> punchSeconds() {
    return Arbitraries.integers().between(0, 86_399).list().ofMaxSize(8);
  }

  /** Events a day long, LEFT and RETURNED mixed, clustered so they often fall inside sessions. */
  @Provide
  Arbitrary<List<AwayStretches.Event>> events() {
    Arbitrary<AwayStretches.Event> one = Combinators.combine(
        Arbitraries.integers().between(-3_600, 90_000),
        Arbitraries.of(PresenceEventKind.class),
        Arbitraries.strings().alpha().ofLength(6))
        .as((s, k, id) -> new AwayStretches.Event(id, k, START.plusSeconds(s)));
    return one.list().ofMaxSize(16);
  }

  /** null = the day is over; else a moment of the day. */
  @Provide
  Arbitrary<Integer> nowSecond() {
    return Arbitraries.integers().between(0, 86_399).injectNull(0.3);
  }

  private static List<AwayStretches.Session> sessions(List<Integer> seconds) {
    List<Instant> times = new ArrayList<>();
    seconds.stream().sorted().forEach(s -> times.add(START.plusSeconds(s)));
    return AwayStretches.sessionsOfTimes(times);
  }

  @Property(tries = 500)
  void stretchesNeverOverlapAndNeverPassTheCheckOut(
      @ForAll("punchSeconds") List<Integer> punches,
      @ForAll("events") List<AwayStretches.Event> events,
      @ForAll("nowSecond") Integer nowSecond) {
    List<AwayStretches.Session> sessions = sessions(punches);
    Instant now = nowSecond != null ? START.plusSeconds(nowSecond) : null;
    List<AwayStretches.Stretch> stretches = AwayStretches.of(events, sessions, DAY, now);

    Instant previousEnd = null;
    for (AwayStretches.Stretch s : stretches) {
      assertFalse(s.end().isBefore(s.from()), s.toString());
      assertFalse(s.from().isBefore(START) || s.end().isAfter(END), "inside the day " + s);
      if (previousEnd != null) {
        assertFalse(s.from().isBefore(previousEnd), "overlap at " + s);
      }
      previousEnd = s.end();
      // it starts inside a check-in session and ends no later than that session's check-out
      AwayStretches.Session session = AwayStretches.sessionAt(sessions, s.from());
      assertNotNull(session, "a stretch starts while checked in: " + s);
      if (session.out() != null) {
        assertFalse(s.end().isAfter(session.out()), "past the check-out: " + s);
      }
      if (now != null && s.endedBy() == AwayStretches.End.NOW) {
        // still away: measured to now (to the start, for an event the phone dated after now)
        assertFalse(s.end().isAfter(now) && s.end().isAfter(s.from()), s.toString());
      }
    }
  }

  @Property(tries = 500)
  void aStretchShorterThanTheLimitNeverCounts(
      @ForAll("punchSeconds") List<Integer> punches,
      @ForAll("events") List<AwayStretches.Event> events,
      @ForAll("nowSecond") Integer nowSecond,
      @ForAll("limits") int limit, @ForAll boolean workHoursOnly) {
    Instant now = nowSecond != null ? START.plusSeconds(nowSecond) : null;
    AwayStretches.Rule rule = new AwayStretches.Rule(limit, workHoursOnly, LocalTime.of(9, 0),
        LocalTime.of(21, 0));
    List<AwayStretches.Stretch> counting =
        AwayStretches.counting(events, sessions(punches), DAY, now, rule);
    for (AwayStretches.Stretch s : counting) {
      assertTrue(Duration.between(s.from(), s.end()).compareTo(Duration.ofMinutes(limit)) >= 0,
          s + " under " + limit + " min");
    }
    for (AwayStretches.Stretch s : AwayStretches.of(events, sessions(punches), DAY, now)) {
      if (Duration.between(s.from(), s.end()).compareTo(Duration.ofMinutes(limit)) < 0) {
        assertFalse(AwayStretches.counts(s, DAY, rule), s.toString());
      }
    }
  }

  @Provide
  Arbitrary<Integer> limits() {
    return Arbitraries.integers().between(5, 120);
  }
}
