package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * At most 20 order placements (and 60 menu reads) per minute per (table, client IP). Keyed on the table as well as
 * the IP because everyone on a cafe's Wi-Fi shares one IP.
 *
 * <p>shortcut: in-memory counts, correct on one API instance (a caller gets at most N times the
 * limit on N); move to Mongo or Redis if the API runs more than one instance.
 */
@Component
public class CafeQrRateLimiter {

  static final int MAX_PER_MINUTE = 20;
  static final int MAX_MENU_PER_MINUTE = 60;
  /** A menu of 40 dishes loads 40 photos at once, and the whole cafe shares one IP. */
  static final int MAX_PHOTO_PER_MINUTE = 600;
  /** A guest sheet asks for a quote on every tap, so the allowance is generous. */
  static final int MAX_QUOTE_PER_MINUTE = 600;
  private static final long WINDOW_MILLIS = 60_000;
  private static final int MAX_TRACKED = 10_000;

  Clock clock = Clock.systemUTC();
  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

  /** Counts one placement and throws 429 when this minute's allowance is used up. */
  public void check(String tableId, String clientIp) {
    count(tableId + "|" + clientIp, MAX_PER_MINUTE, "Too many orders from here. Wait a minute.");
  }

  /** Counts one menu request; reads are cheaper than orders so the allowance is larger. */
  public void checkMenu(String tableId, String clientIp) {
    count("menu|" + tableId + "|" + clientIp, MAX_MENU_PER_MINUTE, "Too many requests from here. Wait a minute.");
  }

  /** Counts one photo request; a menu page loads many at once, so the allowance is large. */
  public void checkPhoto(String tableId, String clientIp) {
    count("photo|" + tableId + "|" + clientIp, MAX_PHOTO_PER_MINUTE, "Too many requests from here. Wait a minute.");
  }

  /** Counts one price quote for a dish being configured. */
  public void checkQuote(String tableId, String clientIp) {
    count("quote|" + tableId + "|" + clientIp, MAX_QUOTE_PER_MINUTE, "Too many requests from here. Wait a minute.");
  }

  private void count(String key, int max, String message) {
    long start = clock.millis() - (clock.millis() % WINDOW_MILLIS);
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
