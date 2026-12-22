package com.inventory.product.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.product.domain.model.UnitConversion;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class LotStockTest {

  @Test
  void theStoredBaseCountWins() {
    assertEquals(7, LotStock.currentBase(7, new BigDecimal("2"), new UnitConversion("STRIP", 10), 10));
  }

  @Test
  void aMissingBaseCountIsTheDisplayCountTimesTheConversionFactor() {
    assertEquals(25, LotStock.currentBase(null, new BigDecimal("2.5"), new UnitConversion("STRIP", 10), null));
  }

  @Test
  void unitsPerPackIsUsedWhenTheConversionHasNoFactor() {
    assertEquals(12, LotStock.currentBase(null, new BigDecimal("2"), new UnitConversion("BOX", null), 6));
  }

  @Test
  void noConversionCountsOneToOne() {
    assertEquals(3, LotStock.currentBase(null, new BigDecimal("3"), null, null));
  }

  @Test
  void noCountsAtAllIsZero() {
    assertEquals(0, LotStock.currentBase(null, null, null, null));
  }
}
