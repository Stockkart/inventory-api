package com.inventory.hr.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * "Max days in a row" for a leave type (team-app-fixes R9.2). The run of a request is the request
 * plus every other request of the same type that touches it, directly or through another one: two
 * requests touch when they overlap, sit side by side, or only non-working days (weekly offs and
 * holidays) lie between them. The run's length is its working days; a date covered only by a
 * half-day request counts half. Pure, so {@code LeaveRunRuleProperties} can check it; the caller
 * decides which requests take part (PENDING, APPROVED and CANCEL_REQUESTED of the same type).
 */
public final class LeaveRunRule {

  static final BigDecimal HALF = new BigDecimal("0.5");

  private LeaveRunRule() {}

  /** One request's dates; {@code halfDay} only when {@code from} equals {@code to}. */
  public record Span(LocalDate from, LocalDate to, boolean halfDay) {}

  /**
   * Working days in the run {@code request} belongs to.
   *
   * @param others the employee's other requests of the same type; order does not matter
   * @param working true for a working date (not a holiday, not a weekly off)
   */
  public static BigDecimal runDays(Span request, Collection<Span> others,
      Predicate<LocalDate> working) {
    List<Span> run = new ArrayList<>();
    run.add(request);
    List<Span> rest = new ArrayList<>(others);
    LocalDate start = request.from();
    LocalDate end = request.to();
    boolean grew = true;
    while (grew) {
      grew = false;
      for (int i = 0; i < rest.size(); i++) {
        Span s = rest.get(i);
        if (touches(s, start, end, working)) {
          run.add(s);
          rest.remove(i--);
          if (s.from().isBefore(start)) {
            start = s.from();
          }
          if (s.to().isAfter(end)) {
            end = s.to();
          }
          grew = true;
        }
      }
    }
    BigDecimal days = BigDecimal.ZERO;
    for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
      if (working.test(d)) {
        days = days.add(cover(run, d));
      }
    }
    return days;
  }

  /** "Casual leave: at most 3 days in a row" (a type already named "… leave" is not doubled). */
  public static String limitMessage(String typeName, int maxDays) {
    String label;
    if (typeName == null || typeName.isBlank()) {
      label = "This leave type";
    } else {
      String name = typeName.trim();
      label = name.toLowerCase(Locale.ROOT).endsWith("leave") ? name : name + " leave";
    }
    return label + ": at most " + maxDays + (maxDays == 1 ? " day" : " days") + " in a row";
  }

  /** Overlapping, adjacent, or apart by non-working dates only. */
  private static boolean touches(Span s, LocalDate start, LocalDate end,
      Predicate<LocalDate> working) {
    if (!s.from().isAfter(end) && !s.to().isBefore(start)) {
      return true;
    }
    if (s.to().isBefore(start)) {
      return onlyOffDaysBetween(s.to(), start, working);
    }
    return onlyOffDaysBetween(end, s.from(), working);
  }

  /** No working date strictly between {@code a} and {@code b} ({@code a} before {@code b}). */
  private static boolean onlyOffDaysBetween(LocalDate a, LocalDate b,
      Predicate<LocalDate> working) {
    for (LocalDate d = a.plusDays(1); d.isBefore(b); d = d.plusDays(1)) {
      if (working.test(d)) {
        return false;
      }
    }
    return true;
  }

  /** 1 when a full-day span of the run covers the date, else 0.5 for a half-day one, else 0. */
  private static BigDecimal cover(List<Span> run, LocalDate d) {
    BigDecimal best = BigDecimal.ZERO;
    for (Span s : run) {
      if (!d.isBefore(s.from()) && !d.isAfter(s.to())) {
        if (!s.halfDay()) {
          return BigDecimal.ONE;
        }
        best = HALF;
      }
    }
    return best;
  }
}
