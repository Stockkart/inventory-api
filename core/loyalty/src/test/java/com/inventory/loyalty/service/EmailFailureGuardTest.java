package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.loyalty.domain.model.LoyaltyMembership;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EmailFailureGuardTest {

  private static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");
  private final EmailFailureGuard guard = new EmailFailureGuard();

  private static LoyaltyMembership failures(int count, Instant since) {
    LoyaltyMembership m = new LoyaltyMembership();
    m.setEmailFailures(count);
    m.setEmailFailuresSince(since);
    return m;
  }

  @Test
  void blocksAfterFiveWrongEmailsForFifteenMinutes() {
    assertFalse(guard.blocked(failures(4, NOW.minusSeconds(60)), NOW));
    assertTrue(guard.blocked(failures(5, NOW.minusSeconds(60)), NOW));
    assertFalse(guard.blocked(failures(5, NOW.minusSeconds(901)), NOW));
    assertFalse(guard.blocked(failures(0, null), NOW));
  }
}
