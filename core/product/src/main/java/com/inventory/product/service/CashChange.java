package com.inventory.product.service;

import com.inventory.common.exception.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Change handed back when a customer pays the cash part of a bill with more than it comes to.
 * Customer Paid is optional: when it is absent nothing is recorded or printed. It never touches the
 * bill's cash / online / credit legs, so totals, tax and the books see only the cash due.
 */
public final class CashChange {

  /** Change at or above this is taken as a typo (15500 for 1550); a ₹2000 note on a ₹10 bill still fits. */
  static final BigDecimal MAX_CHANGE = new BigDecimal("2000");

  /** What the customer handed over and what went back, both at 2 dp. */
  public record Result(BigDecimal cashReceived, BigDecimal changeReturned) {}

  private CashChange() {}

  /**
   * @param cashDue the cash this payment collects (the counter's cash leg, not prepaid cash)
   * @param cashReceived what the customer handed over; null = exact cash, nothing to record
   * @return null when {@code cashReceived} is null
   */
  public static Result of(BigDecimal cashDue, BigDecimal cashReceived) {
    if (cashReceived == null) {
      return null;
    }
    BigDecimal due = (cashDue == null ? BigDecimal.ZERO : cashDue).setScale(2, RoundingMode.HALF_UP);
    BigDecimal received = cashReceived.setScale(2, RoundingMode.HALF_UP);
    if (due.signum() <= 0) {
      throw new ValidationException("Customer paid applies to cash only");
    }
    if (received.compareTo(due) < 0) {
      throw new ValidationException("Customer paid is less than the cash due");
    }
    BigDecimal change = received.subtract(due);
    if (change.compareTo(MAX_CHANGE) >= 0) {
      throw new ValidationException("Amount refund looks too high. Check customer paid");
    }
    return new Result(received, change);
  }
}
