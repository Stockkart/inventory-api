package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Worked examples of {@link LeaveRunRule} (team-app-fixes R9.2) on a Sunday-off calendar. */
class LeaveRunRuleTest {

  /** Sundays off, and Thursday 8 January 2026 a holiday. */
  private static final Predicate<LocalDate> WORKING = d -> d.getDayOfWeek() != DayOfWeek.SUNDAY
      && !d.equals(LocalDate.of(2026, 1, 8));

  private static LeaveRunRule.Span span(String from, String to) {
    return new LeaveRunRule.Span(LocalDate.parse(from), LocalDate.parse(to), false);
  }

  private static BigDecimal run(LeaveRunRule.Span request, LeaveRunRule.Span... others) {
    return LeaveRunRule.runDays(request, List.of(others), WORKING);
  }

  @Test
  void requestsAcrossAWeeklyOffAreOneRun() {
    // Fri 2 – Sat 3, then Mon 5: the Sunday between does not break or count
    assertEquals(new BigDecimal("3"), run(span("2026-01-05", "2026-01-05"),
        span("2026-01-02", "2026-01-03")));
  }

  @Test
  void aHolidayInsideOrBetweenIsNotCounted() {
    // Wed 7, holiday Thu 8, Fri 9: two working days, one run
    assertEquals(new BigDecimal("2"), run(span("2026-01-09", "2026-01-09"),
        span("2026-01-07", "2026-01-07")));
    assertEquals(new BigDecimal("2"), run(span("2026-01-07", "2026-01-09")));
  }

  @Test
  void aWorkingDayBetweenBreaksTheRun() {
    // Mon 5 and Wed 7 with Tue 6 worked
    assertEquals(BigDecimal.ONE, run(span("2026-01-07", "2026-01-07"),
        span("2026-01-05", "2026-01-05")));
  }

  @Test
  void aChainOfRequestsJoinsThroughTheMiddleOne() {
    assertEquals(new BigDecimal("4"), run(span("2026-01-12", "2026-01-12"),
        span("2026-01-14", "2026-01-15"), span("2026-01-13", "2026-01-13")));
  }

  @Test
  void aHalfDayNextToTheRunCountsHalf() {
    LeaveRunRule.Span half = new LeaveRunRule.Span(LocalDate.parse("2026-01-14"),
        LocalDate.parse("2026-01-14"), true);
    assertEquals(new BigDecimal("2.5"), run(span("2026-01-12", "2026-01-13"), half));
  }

  @Test
  void theMessageNamesTheTypeAndTheLimit() {
    assertEquals("Casual leave: at most 3 days in a row", LeaveRunRule.limitMessage("Casual", 3));
    assertEquals("Unpaid leave: at most 1 day in a row",
        LeaveRunRule.limitMessage("Unpaid leave", 1));
    assertEquals("This leave type: at most 5 days in a row", LeaveRunRule.limitMessage(" ", 5));
  }

  @Test
  void aloneARequestIsItsOwnRun() {
    assertEquals(new BigDecimal("5"), run(span("2026-01-05", "2026-01-10")));
    assertEquals(BigDecimal.ZERO, LeaveRunRule.runDays(span("2026-01-04", "2026-01-04"),
        List.of(), d -> !Set.of(DayOfWeek.SUNDAY).contains(d.getDayOfWeek())));
  }
}
