package com.inventory.plan.utils;

import com.inventory.plan.domain.model.BrokerCutType;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The cut an HR plan voucher pays its named broker. Creation, the admin preview and the sale all call this
 * so they never disagree.
 */
public final class BrokerCutCalculator {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal ZERO = new BigDecimal("0.00");

  private BrokerCutCalculator() {}

  /**
   * {@code amount} is what the broker gets, held to {@code max}; {@code allowed} is false when more was
   * asked or the cut rounds to 0.
   */
  public record BrokerCut(BigDecimal amount, BigDecimal max, boolean allowed) {}

  /**
   * Max is what the shop paid less the base price, both without GST and never below 0. A percent is of the
   * paid amount without GST. Every amount is to paise, HALF_UP.
   */
  public static BrokerCut cut(BrokerCutType type, BigDecimal value, BigDecimal paidInclusive,
      BigDecimal baseInclusive, BigDecimal gstRatePercent) {
    BigDecimal paid = BrokerPoolCalculator.exGst(paidInclusive, gstRatePercent);
    BigDecimal max = paid.subtract(BrokerPoolCalculator.exGst(baseInclusive, gstRatePercent)).max(ZERO);
    BigDecimal asked = switch (type) {
      case PERCENT -> paid.multiply(value).divide(HUNDRED, 2, RoundingMode.HALF_UP);
      case FLAT -> value.setScale(2, RoundingMode.HALF_UP);
    };
    return new BrokerCut(asked.min(max), max, asked.signum() > 0 && asked.compareTo(max) <= 0);
  }
}
