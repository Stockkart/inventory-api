package com.inventory.product.service.vertical;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * How long a QR order's stock hold lasts. Pure arithmetic on a clock the caller passes in.
 *
 * <p>A hold is kept past these only while the cashier is acting on the order; even then it ends
 * with the business day, so a hold left behind by a day-end group close (which writes nothing)
 * stops lowering Available by itself.
 */
public final class CafeHoldPolicy {

  /** Business-day boundary. India Standard Time, not the server's zone (UTC in production). */
  public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

  /** An unpaid pay-first order. */
  public static final Duration UNPAID = Duration.ofMinutes(5);
  /** A guest says they paid; protects a real payment while the cashier is busy. */
  public static final Duration PAID_CLAIMED = Duration.ofMinutes(10);
  /** A pay-last order nobody has touched. */
  public static final Duration PAY_LAST_UNTOUCHED = Duration.ofMinutes(30);

  private CafeHoldPolicy() {}

  public static Instant unpaidUntil(Instant now) {
    return now.plus(UNPAID);
  }

  public static Instant paidClaimedUntil(Instant claimedAt) {
    return claimedAt.plus(PAID_CLAIMED);
  }

  public static Instant payLastUntil(Instant now) {
    return now.plus(PAY_LAST_UNTOUCHED);
  }

  /** The next midnight in {@link #BUSINESS_ZONE}: how long a cashier-kept hold lasts. */
  public static Instant keptUntil(Instant now) {
    return now.atZone(BUSINESS_ZONE).toLocalDate().plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant();
  }
}
