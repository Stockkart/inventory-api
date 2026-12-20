package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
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
  void aKeptHoldEndsAtTheNextMidnightInIndia() {
    // 12:00 IST on 19 Dec ends at 00:00 IST on 20 Dec = 18:30 UTC on 19 Dec.
    assertEquals(Instant.parse("2026-12-19T18:30:00Z"), CafeHoldPolicy.keptUntil(NOON));
  }

  @Test
  void justAfterMidnightInIndiaIsTheNewDayEvenThoughUtcIsStillTheOldOne() {
    Instant oneMinutePastMidnightIst = Instant.parse("2026-12-19T18:31:00Z");
    assertEquals(Instant.parse("2026-12-20T18:30:00Z"), CafeHoldPolicy.keptUntil(oneMinutePastMidnightIst));
  }

  @Test
  void justBeforeMidnightInIndiaStillEndsTonight() {
    Instant lateEvening = Instant.parse("2026-12-19T18:29:00Z"); // 23:59 IST
    assertEquals(Instant.parse("2026-12-19T18:30:00Z"), CafeHoldPolicy.keptUntil(lateEvening));
  }
}
