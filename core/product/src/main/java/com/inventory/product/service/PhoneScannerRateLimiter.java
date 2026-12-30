package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Per-minute allowances for the phone scanner's public paths: connecting (per client IP, so a
 * 6-digit code cannot be guessed quickly), scans and status reads (per phone).
 *
 * <p>shortcut: in-memory counts, correct on one API instance (a caller gets at most N times the
 * limit on N); the same trade-off as {@code CafeQrRateLimiter}.
 */
@Component
public class PhoneScannerRateLimiter {

  static final int MAX_CLAIMS_PER_MINUTE = 10;
  /** Two scans a second for a whole minute is far beyond a person at a counter. */
  static final int MAX_SCANS_PER_MINUTE = 120;
  /** The phone asks every 10 seconds; a reload or two on top is fine. */
  static final int MAX_STATUS_PER_MINUTE = 30;
  private static final long WINDOW_MILLIS = 60_000;
  private static final int MAX_TRACKED = 10_000;

  Clock clock = Clock.systemUTC();
  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

  public void checkClaim(String clientIp) {
    count("claim|" + clientIp, MAX_CLAIMS_PER_MINUTE, "Too many tries. Wait a minute and try again.");
  }

  public void checkScan(String deviceTokenHash) {
    count("scan|" + deviceTokenHash, MAX_SCANS_PER_MINUTE, "Too many scans. Wait a moment.");
  }

  public void checkStatus(String deviceTokenHash) {
    count("status|" + deviceTokenHash, MAX_STATUS_PER_MINUTE, "Too many requests. Wait a minute.");
  }

  private void count(String key, int max, String message) {
    long now = clock.millis();
    long start = now - (now % WINDOW_MILLIS);
    Window window =
        windows.compute(key, (k, cur) -> cur == null || cur.start != start ? new Window(start) : cur);
    if (window.count.incrementAndGet() > max) {
      throw new BaseException(ErrorCode.TOO_MANY_REQUESTS, message);
    }
    if (windows.size() > MAX_TRACKED) {
      windows.entrySet().removeIf(e -> e.getValue().start != start);
    }
  }

  private static final class Window {
    private final long start;
    private final AtomicInteger count = new AtomicInteger();

    private Window(long start) {
      this.start = start;
    }
  }
}
