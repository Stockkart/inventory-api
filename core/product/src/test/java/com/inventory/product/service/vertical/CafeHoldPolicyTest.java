package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.pluginengine.IndiaBusinessDay;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class CafeHoldPolicyTest {

  private static final Instant NOON = Instant.parse("2026-12-19T06:30:00Z"); // 12:00 IST

  @Test
  void durationsAreFiveTenAndThirtyMinutes() {
    assertEquals(NOON.plusSeconds(5 * 60), CafeHoldPolicy.unpaidUntil(NOON));
    assertEquals(NOON.plusSeconds(10 * 60), CafeHoldPolicy.paidClaimedUntil(NOON));
    assertEquals(NOON.plusSeconds(30 * 60), CafeHoldPolicy.payLastUntil(NOON));
  }

  @Test
  void aKeptHoldEndsWithTheGroupsBusinessDayInIndia() {
    // 19 Dec ends 00:00 IST on 20 Dec, plus 3h grace = 03:00 IST = 21:30 UTC on 19 Dec, whenever the cashier acted.
    assertEquals(Instant.parse("2026-12-19T21:30:00Z"), CafeHoldPolicy.keptUntil(LocalDate.of(2026, 12, 19)));
  }

  @Test
  void anOlderGroupsHoldEndsOnItsOwnDayNotTheCashiersDay() {
    assertEquals(Instant.parse("2026-12-18T21:30:00Z"), CafeHoldPolicy.keptUntil(LocalDate.of(2026, 12, 18)));
  }

  @Test
  void aHoldFromLastNightSurvivesJustPastMidnightButNotTheGrace() {
    Instant kept = CafeHoldPolicy.keptUntil(LocalDate.of(2026, 12, 19));
    assertTrue(kept.isAfter(Instant.parse("2026-12-19T19:00:00Z"))); // 00:30 IST on 20 Dec
    assertFalse(kept.isAfter(Instant.parse("2026-12-19T22:00:00Z"))); // 03:30 IST
  }

  @Test
  void todayIsTheIndianDateEvenWhenUtcIsStillYesterday() {
    // 00:30 IST on 20 Dec is 19:00 UTC on 19 Dec
    assertEquals(
        LocalDate.of(2026, 12, 20),
        IndiaBusinessDay.today(Clock.fixed(Instant.parse("2026-12-19T19:00:00Z"), ZoneOffset.UTC)));
  }
}
