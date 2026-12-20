package com.inventory.pluginengine;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** The shop's business date. India Standard Time, not the server's zone (UTC in production). */
public final class IndiaBusinessDay {

  public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

  private IndiaBusinessDay() {}

  public static LocalDate today() {
    return today(Clock.systemUTC());
  }

  public static LocalDate today(Clock clock) {
    return LocalDate.now(clock.withZone(ZONE));
  }
}
