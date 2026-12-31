package com.inventory.plan.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.utils.BrokerCutCalculator.BrokerCut;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BrokerCutCalculatorTest {

  @ParameterizedTest
  @CsvSource({
      "FLAT,    500, 2000, 1410, 500.00, 500.00, true",
      "FLAT,    500, 2000, 1411, 499.16, 499.16, false",
      "PERCENT, 10,  2000, 1800, 169.49, 169.50, true",
      "PERCENT, 10,  3500, 3150, 296.61, 296.61, true",
      "PERCENT, 100, 2000, 2000, 0.00,   0.00,   false"
  })
  void theCutIsHeldToTheRoomAboveTheBasePriceWithoutGst(BrokerCutType type, BigDecimal value, BigDecimal paid,
      BigDecimal base, BigDecimal amount, BigDecimal max, boolean allowed) {
    // equality of the record also pins the two decimals
    assertEquals(new BrokerCut(amount, max, allowed),
        BrokerCutCalculator.cut(type, value, paid, base, new BigDecimal("18")));
  }

  @Test
  void aPriceBelowTheBasePriceLeavesNothing() {
    assertEquals(new BrokerCut(new BigDecimal("0.00"), new BigDecimal("0.00"), false),
        BrokerCutCalculator.cut(BrokerCutType.FLAT, BigDecimal.TEN, new BigDecimal("1000"),
            new BigDecimal("1500"), new BigDecimal("18")));
  }

  @Test
  void aCutThatRoundsToNothingIsNotAllowed() {
    assertEquals(new BrokerCut(new BigDecimal("0.00"), new BigDecimal("500.00"), false),
        BrokerCutCalculator.cut(BrokerCutType.PERCENT, new BigDecimal("0.0001"), new BigDecimal("2000"),
            new BigDecimal("1410"), new BigDecimal("18")));
  }
}
