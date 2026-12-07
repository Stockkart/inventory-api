package com.inventory.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/** A charge shared over lines never loses or invents a paisa, and never goes negative. */
class ChargeSpreadTest {

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  @Test
  void sharesByWeightWithTheLeftoverOnTheLastLine() {
    // 100 over 1 : 1 : 1 cannot split evenly: 33.33, 33.33, then 33.34 so it adds up.
    List<BigDecimal> shares = ChargeSpread.shares(bd("100"), List.of(bd("10"), bd("10"), bd("10")));
    assertEquals(List.of(bd("33.33"), bd("33.33"), bd("33.34")), shares);
  }

  @Test
  void linesWithoutValueGetNothingAndTheLeftoverGoesToTheLastValuedLine() {
    List<BigDecimal> shares =
        ChargeSpread.shares(bd("50"), Arrays.asList(bd("1000"), BigDecimal.ZERO, bd("1000"), null));
    assertEquals(List.of(bd("25.00"), BigDecimal.ZERO, bd("25.00"), BigDecimal.ZERO), shares);
  }

  @Test
  void noValueAnywhereOrNoChargeGivesZeros() {
    assertEquals(List.of(BigDecimal.ZERO, BigDecimal.ZERO),
        ChargeSpread.shares(bd("50"), List.of(BigDecimal.ZERO, BigDecimal.ZERO)));
    assertEquals(List.of(BigDecimal.ZERO), ChargeSpread.shares(BigDecimal.ZERO, List.of(bd("10"))));
    assertEquals(List.of(BigDecimal.ZERO), ChargeSpread.shares(null, List.of(bd("10"))));
  }

  @Provide
  Arbitrary<List<BigDecimal>> weights() {
    return Arbitraries.integers().between(0, 5_000_000)
        .map(paise -> BigDecimal.valueOf(paise, 2))
        .list().ofMinSize(1).ofMaxSize(12);
  }

  @Property
  void sharesAddUpToTheChargeAndNoneIsNegative(
      @ForAll("weights") List<BigDecimal> weights,
      @ForAll("charge") BigDecimal charge) {
    List<BigDecimal> shares = ChargeSpread.shares(charge, weights);
    assertEquals(weights.size(), shares.size());
    boolean anyWeight = weights.stream().anyMatch(w -> w.signum() > 0);
    BigDecimal sum = shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    for (int i = 0; i < shares.size(); i++) {
      assertTrue(shares.get(i).signum() >= 0, "share " + i + " negative: " + shares);
      if (weights.get(i).signum() <= 0) {
        assertEquals(0, shares.get(i).signum(), "a line without value took a share");
      }
    }
    if (anyWeight) {
      assertEquals(0, charge.setScale(2).compareTo(sum), "shares " + shares + " for " + charge);
    } else {
      assertEquals(0, sum.signum());
    }
  }

  @Provide
  Arbitrary<BigDecimal> charge() {
    return Arbitraries.integers().between(1, 10_000_000).map(paise -> BigDecimal.valueOf(paise, 2));
  }
}
