package com.inventory.product.service.vertical;

import com.inventory.pluginengine.IndiaBusinessDay;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
  public static final ZoneId BUSINESS_ZONE = IndiaBusinessDay.ZONE;

  /** An unpaid pay-first order. */
  public static final Duration UNPAID = Duration.ofMinutes(5);
  /** A guest says they paid; protects a real payment while the cashier is busy. */
  public static final Duration PAID_CLAIMED = Duration.ofMinutes(10);
  /** A pay-last order nobody has touched. */
  public static final Duration PAY_LAST_UNTOUCHED = Duration.ofMinutes(30);

  /** Late-night sessions finish after midnight: a kept hold outlives the business day by this. */
  public static final Duration DAY_END_GRACE = Duration.ofHours(3);

  private CafeHoldPolicy() {}

  public static LocalDate today() {
    return IndiaBusinessDay.today();
  }

  public static Instant unpaidUntil(Instant now) {
    return now.plus(UNPAID);
  }

  public static Instant paidClaimedUntil(Instant claimedAt) {
    return claimedAt.plus(PAID_CLAIMED);
  }

  public static Instant payLastUntil(Instant now) {
    return now.plus(PAY_LAST_UNTOUCHED);
  }

  /**
   * The end of the group's business day (midnight after {@code businessDate}, in {@link
   * #BUSINESS_ZONE}) plus {@link #DAY_END_GRACE}: how long a cashier-kept hold lasts. Not the midnight after the cashier's
   * action, which could outlive the group.
   */
  public static Instant keptUntil(LocalDate businessDate) {
    return businessDate.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant().plus(DAY_END_GRACE);
  }
}
