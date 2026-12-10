package com.inventory.user.service.signup;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * At most 10 sign-up code requests per client address per clock hour, counted per container (with
 * N containers an address gets at most N times that). Fixed windows, like {@code
 * AdminSignInLimiter}. Every request counts, refused or not.
 */
@Component
public class SignupOtpIpLimiter {

  static final String TOO_MANY = "Too many sign-up attempts, try again in an hour";
  private static final long WINDOW_MILLIS = 3_600_000;

  int maxPerHour = 10;

  Clock clock = Clock.systemUTC();

  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

  /** Counts this request; throws 429 once the address is past its limit for the hour. */
  public void check(String clientAddress) {
    long now = clock.millis();
    long start = now - (now % WINDOW_MILLIS);
    String key = clientAddress == null ? "" : clientAddress;
    int count = windows.compute(key,
        (k, current) -> current == null || current.start != start ? new Window(start) : current)
        .count.incrementAndGet();
    if (windows.size() > 10_000) {
      windows.entrySet().removeIf(e -> e.getValue().start != start);
    }
    if (count > maxPerHour) {
      throw new BaseException(ErrorCode.TOO_MANY_REQUESTS, TOO_MANY);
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
