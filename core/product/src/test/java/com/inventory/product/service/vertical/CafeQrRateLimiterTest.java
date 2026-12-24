package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.BaseException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class CafeQrRateLimiterTest {

  @Test
  void twentyPerMinutePerTableAndIpThenRefusedUntilTheNextMinute() {
    CafeQrRateLimiter limiter = new CafeQrRateLimiter();
    limiter.clock = Clock.fixed(Instant.parse("2026-12-19T10:00:10Z"), ZoneOffset.UTC);
    for (int i = 0; i < 20; i++) {
      limiter.check("t1", "1.2.3.4");
    }
    assertThrows(BaseException.class, () -> limiter.check("t1", "1.2.3.4"));
    assertDoesNotThrow(() -> limiter.check("t2", "1.2.3.4"), "another table has its own allowance");
    assertDoesNotThrow(() -> limiter.check("t1", "5.6.7.8"), "another phone IP too");
    limiter.clock = Clock.fixed(Instant.parse("2026-12-19T10:01:01Z"), ZoneOffset.UTC);
    assertDoesNotThrow(() -> limiter.check("t1", "1.2.3.4"));
  }

  @Test
  void menuReadsHaveTheirOwnLargerAllowance() {
    CafeQrRateLimiter limiter = new CafeQrRateLimiter();
    limiter.clock = Clock.fixed(Instant.parse("2026-12-19T10:00:10Z"), ZoneOffset.UTC);
    for (int i = 0; i < CafeQrRateLimiter.MAX_MENU_PER_MINUTE; i++) {
      limiter.checkMenu("t1", "1.2.3.4");
    }
    assertThrows(BaseException.class, () -> limiter.checkMenu("t1", "1.2.3.4"));
    assertDoesNotThrow(() -> limiter.check("t1", "1.2.3.4"), "orders count separately");
  }

  @Test
  void photosHaveTheirOwnAllowance() {
    CafeQrRateLimiter limiter = new CafeQrRateLimiter();
    limiter.clock = Clock.fixed(Instant.parse("2026-12-19T10:00:10Z"), ZoneOffset.UTC);
    for (int i = 0; i < 600; i++) {
      limiter.checkPhoto("t1", "1.2.3.4");
    }
    assertThrows(BaseException.class, () -> limiter.checkPhoto("t1", "1.2.3.4"));
    assertDoesNotThrow(() -> limiter.checkMenu("t1", "1.2.3.4"), "menu reads count separately");
  }

  @Test
  void quotesHaveTheirOwnAllowance() {
    CafeQrRateLimiter limiter = new CafeQrRateLimiter();
    limiter.clock = Clock.fixed(Instant.parse("2026-12-19T10:00:10Z"), ZoneOffset.UTC);
    for (int i = 0; i < 600; i++) {
      limiter.checkQuote("t1", "1.2.3.4");
    }
    assertThrows(BaseException.class, () -> limiter.checkQuote("t1", "1.2.3.4"));
    assertDoesNotThrow(() -> limiter.checkMenu("t1", "1.2.3.4"), "menu reads count separately");
  }
}
