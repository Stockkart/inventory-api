package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** A count's loss is spread over the days it built up, never booked as one spike on the count day. */
class PurchaseSuggestionMathSpreadTest {

  @Test
  void spreadsEvenlyOverTheDaysBetweenCounts() {
    // previous count 12 days ago, this count 2 days ago: 300 g over 10 days, all in the newest block
    assertThat(PurchaseSuggestionMath.spread(300, 12, 2, 30, 3)).containsExactly(300, 0, 0);
    // weeks: days 2-7 in week 0 (5 days), days 7-12 in week 1 (5 days)
    long[] weeks = PurchaseSuggestionMath.spread(300, 12, 2, 7, PurchaseSuggestionMath.WEEKS);
    assertThat(weeks[0]).isEqualTo(150);
    assertThat(weeks[1]).isEqualTo(150);
  }

  @Test
  void crossesABlockBoundary() {
    // 40 days ago to 20 days ago: 10 days in block 0, 10 in block 1
    assertThat(PurchaseSuggestionMath.spread(200, 40, 20, 30, 3)).containsExactly(100, 100, 0);
  }

  @Test
  void partBeforeTheLookBackIsDropped() {
    // 120 days ago to 60 days ago: half of it is older than 90 days
    assertThat(PurchaseSuggestionMath.spread(600, 120, 60, 30, 3)).containsExactly(0, 0, 300);
  }

  @Test
  void sameDayBooksOnTheCountDay() {
    assertThat(PurchaseSuggestionMath.spread(90, 35, 35, 30, 3)).containsExactly(0, 90, 0);
    assertThat(PurchaseSuggestionMath.spread(90, 120, 120, 30, 3)).containsExactly(0, 0, 0);
  }

  @Test
  void negativeFoundExtraSpreadsToo() {
    assertThat(PurchaseSuggestionMath.spread(-200, 40, 20, 30, 3)).containsExactly(-100, -100, 0);
  }

  @Test
  void bucketsAddUpExactly() {
    long[] out = PurchaseSuggestionMath.spread(100, 89, 0, 7, PurchaseSuggestionMath.WEEKS);
    assertThat(Arrays.stream(out).sum()).isEqualTo(100);
    assertThat(Arrays.stream(out).boxed()).allSatisfy(v -> assertThat(v).isBetween(5L, 8L));
  }
}
