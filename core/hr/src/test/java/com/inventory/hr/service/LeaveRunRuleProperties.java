// Feature: team-app-fixes, Property: the "max days in a row" run is a closure of touching requests
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * {@link LeaveRunRule} (team-app-fixes R9.2) for any requests and any calendar of off days:
 *
 * <ul>
 *   <li>alone, a request's run is its own working days (0.5 for a half day);
 *   <li>the run never shrinks when another request is added, and never exceeds the working days
 *       of every request together;
 *   <li>the order of the other requests does not matter;
 *   <li>two requests see the same run from either side;
 *   <li>a request separated from the run by a working day nobody took never joins it.
 * </ul>
 *
 * <p><b>Validates: Requirements 9.2</b>
 */
class LeaveRunRuleProperties {

  private static final LocalDate BASE = LocalDate.of(2026, 1, 1);
  private static final int HORIZON = 80;

  @Provide
  Arbitrary<LeaveRunRule.Span> spans() {
    return Combinators.combine(Arbitraries.integers().between(0, HORIZON - 10),
            Arbitraries.integers().between(0, 6), Arbitraries.of(true, false))
        .as((start, length, half) -> {
          LocalDate from = BASE.plusDays(start);
          boolean halfDay = half && length == 0;
          return new LeaveRunRule.Span(from, from.plusDays(halfDay ? 0 : length), halfDay);
        });
  }

  @Provide
  Arbitrary<List<LeaveRunRule.Span>> others() {
    return spans().list().ofMaxSize(6);
  }

  /** Day offsets from {@link #BASE} that are weekly offs or holidays. */
  @Provide
  Arbitrary<Set<Integer>> offDays() {
    return Arbitraries.integers().between(0, HORIZON).set().ofMaxSize(30);
  }

  private static Predicate<LocalDate> working(Set<Integer> offDays) {
    return d -> !offDays.contains((int) (d.toEpochDay() - BASE.toEpochDay()));
  }

  private static BigDecimal ownDays(LeaveRunRule.Span s, Predicate<LocalDate> working) {
    BigDecimal days = BigDecimal.ZERO;
    for (LocalDate d = s.from(); !d.isAfter(s.to()); d = d.plusDays(1)) {
      if (working.test(d)) {
        days = days.add(s.halfDay() ? LeaveRunRule.HALF : BigDecimal.ONE);
      }
    }
    return days;
  }

  /** Working days covered by any of the spans, a date only half covered counting half. */
  private static BigDecimal unionDays(List<LeaveRunRule.Span> all, Predicate<LocalDate> working) {
    BigDecimal days = BigDecimal.ZERO;
    for (int i = 0; i <= HORIZON + 10; i++) {
      LocalDate d = BASE.plusDays(i);
      if (!working.test(d)) {
        continue;
      }
      BigDecimal best = BigDecimal.ZERO;
      for (LeaveRunRule.Span s : all) {
        if (!d.isBefore(s.from()) && !d.isAfter(s.to())) {
          best = s.halfDay() ? best.max(LeaveRunRule.HALF) : BigDecimal.ONE;
        }
      }
      days = days.add(best);
    }
    return days;
  }

  @Property(tries = 300)
  void aloneTheRunIsTheRequestsOwnWorkingDays(@ForAll("spans") LeaveRunRule.Span request,
      @ForAll("offDays") Set<Integer> offDays) {
    Predicate<LocalDate> working = working(offDays);
    assertEquals(0, ownDays(request, working).compareTo(
        LeaveRunRule.runDays(request, List.of(), working)));
  }

  @Property(tries = 300)
  void addingARequestNeverShrinksTheRunAndTheRunStaysWithinEveryonesDays(
      @ForAll("spans") LeaveRunRule.Span request, @ForAll("others") List<LeaveRunRule.Span> others,
      @ForAll("spans") LeaveRunRule.Span extra, @ForAll("offDays") Set<Integer> offDays) {
    Predicate<LocalDate> working = working(offDays);
    BigDecimal before = LeaveRunRule.runDays(request, others, working);
    List<LeaveRunRule.Span> more = new ArrayList<>(others);
    more.add(extra);
    BigDecimal after = LeaveRunRule.runDays(request, more, working);

    assertTrue(after.compareTo(before) >= 0, before + " → " + after);
    assertTrue(before.compareTo(ownDays(request, working)) >= 0);
    List<LeaveRunRule.Span> all = new ArrayList<>(more);
    all.add(request);
    assertTrue(after.compareTo(unionDays(all, working)) <= 0);
  }

  @Property(tries = 300)
  void theOrderOfTheOtherRequestsDoesNotMatter(@ForAll("spans") LeaveRunRule.Span request,
      @ForAll("others") List<LeaveRunRule.Span> others, @ForAll("offDays") Set<Integer> offDays,
      @ForAll long seed) {
    Predicate<LocalDate> working = working(offDays);
    List<LeaveRunRule.Span> shuffled = new ArrayList<>(others);
    Collections.shuffle(shuffled, new Random(seed));
    assertEquals(0, LeaveRunRule.runDays(request, others, working)
        .compareTo(LeaveRunRule.runDays(request, shuffled, working)));
  }

  @Property(tries = 300)
  void twoRequestsSeeTheSameRunFromEitherSide(@ForAll("spans") LeaveRunRule.Span a,
      @ForAll("spans") LeaveRunRule.Span b, @ForAll("offDays") Set<Integer> offDays) {
    Predicate<LocalDate> working = working(offDays);
    BigDecimal fromA = LeaveRunRule.runDays(a, List.of(b), working);
    BigDecimal fromB = LeaveRunRule.runDays(b, List.of(a), working);
    // joined: one run seen from both; apart: each is its own run
    boolean joined = fromA.compareTo(fromB) == 0;
    boolean apart = fromA.compareTo(ownDays(a, working)) == 0
        && fromB.compareTo(ownDays(b, working)) == 0;
    assertTrue(joined || apart, a + " / " + b + ": " + fromA + " vs " + fromB);
  }

  @Property(tries = 300)
  void aRequestBeyondAnUntakenWorkingDayNeverJoins(@ForAll("spans") LeaveRunRule.Span request,
      @ForAll("offDays") Set<Integer> offDays, @ForAll("gaps") int gap) {
    Predicate<LocalDate> working = d -> !offDays.contains((int) (d.toEpochDay() - BASE.toEpochDay()))
        || d.equals(request.to().plusDays(gap));
    // the day after the request plus gap is forced to be a working day nobody took
    LocalDate start = request.to().plusDays(gap + 1);
    LeaveRunRule.Span later = new LeaveRunRule.Span(start, start.plusDays(2), false);
    assertEquals(0, LeaveRunRule.runDays(request, List.of(), working)
        .compareTo(LeaveRunRule.runDays(request, List.of(later), working)));
  }

  @Provide
  Arbitrary<Integer> gaps() {
    return Arbitraries.integers().between(1, 5);
  }
}
