package com.inventory.product.utils;

import com.inventory.product.domain.model.UnitConversion;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Stock counts of a lot, worked out the same way everywhere Available is shown. */
public final class LotStock {

  private LotStock() {}

  /**
   * A lot's current stock in base units: the stored {@code currentBaseCount}, else the display
   * {@code currentCount} times the display-to-base factor (the conversion's factor, then
   * {@code unitsPerPack}, then 1). Older lots carry only the display count.
   */
  public static int currentBase(
      Integer currentBaseCount,
      BigDecimal currentCount,
      UnitConversion conversion,
      Integer unitsPerPack) {
    if (currentBaseCount != null) {
      return currentBaseCount;
    }
    if (currentCount == null) {
      return 0;
    }
    return currentCount
        .multiply(BigDecimal.valueOf(displayToBaseFactor(conversion, unitsPerPack)))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  /** Base units in one display unit: the conversion's factor, then {@code unitsPerPack}, then 1. */
  public static int displayToBaseFactor(UnitConversion conversion, Integer unitsPerPack) {
    if (conversion != null && conversion.getFactor() != null && conversion.getFactor() > 0) {
      return conversion.getFactor();
    }
    if (unitsPerPack != null && unitsPerPack > 0) {
      return unitsPerPack;
    }
    return 1;
  }
}
