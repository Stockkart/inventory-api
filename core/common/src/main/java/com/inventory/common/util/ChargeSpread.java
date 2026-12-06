package com.inventory.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shares one charge (freight, delivery, packing) over the lines of a bill by their taxable value,
 * so each share can be taxed at its line's rate: "GST on the charge at the items' rates".
 *
 * <p>Shares are rounded down to the paisa and the leftover goes on the last line with a value, so
 * the shares always add up to the charge and no share is ever negative (rounding half-up could
 * push the earlier shares past the charge and leave the last one below zero). Lines with no
 * value get no share. Used by vendor bills and sale bills alike so both sides round the same way.
 */
public final class ChargeSpread {

  private ChargeSpread() {}

  /**
   * One share per weight, in the weights' order: zero where the weight is not positive, and
   * summing exactly to {@code charge} (rounded to the paisa) otherwise. All zeros when no weight
   * is positive or the charge is not positive.
   */
  public static List<BigDecimal> shares(BigDecimal charge, List<BigDecimal> weights) {
    List<BigDecimal> out = new ArrayList<>(Collections.nCopies(weights.size(), BigDecimal.ZERO));
    if (charge == null || charge.signum() <= 0) {
      return out;
    }
    BigDecimal total = BigDecimal.ZERO;
    int last = -1;
    for (int i = 0; i < weights.size(); i++) {
      BigDecimal w = weights.get(i);
      if (w != null && w.signum() > 0) {
        total = total.add(w);
        last = i;
      }
    }
    if (last < 0) {
      return out;
    }
    BigDecimal amount = charge.setScale(2, RoundingMode.HALF_UP);
    BigDecimal shared = BigDecimal.ZERO;
    for (int i = 0; i <= last; i++) {
      BigDecimal w = weights.get(i);
      if (w == null || w.signum() <= 0) {
        continue;
      }
      BigDecimal share = i == last
          ? amount.subtract(shared)
          : w.multiply(amount).divide(total, 2, RoundingMode.DOWN);
      shared = shared.add(share);
      out.set(i, share);
    }
    return out;
  }
}
