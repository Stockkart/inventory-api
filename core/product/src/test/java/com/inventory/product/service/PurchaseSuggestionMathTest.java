package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.inventory.product.service.PurchaseSuggestionMath.LotStock;
import com.inventory.product.service.PurchaseSuggestionMath.Result;
import com.inventory.product.service.PurchaseSuggestionMath.Shelf;
import com.inventory.product.service.PurchaseSuggestionMath.Status;
import java.util.List;
import org.junit.jupiter.api.Test;

class PurchaseSuggestionMathTest {

  /** On the shelf every day of the look-back. */
  private static final double[] FULL = {30, 30, 30};

  private static LotStock lot(long quantity) {
    return new LotStock(quantity, null);
  }

  private static LotStock lot(long quantity, double daysToExpiry) {
    return new LotStock(quantity, daysToExpiry);
  }

  @Test
  void theWorkedExampleFromTheSpec() {
    // Paracetamol: 310, 310, 280 strips in the last three 30-day blocks (newest first), 120 in
    // stock over two lots, 30 days to cover.
    Result r = PurchaseSuggestionMath.suggest(new long[] {310, 310, 280}, FULL, 400, List.of(lot(70), lot(50)), 30);

    assertThat(r.dailySale()).isCloseTo(1830 / 180.0, within(1e-9)); // 10.17 a day
    assertThat(r.usableStock()).isEqualTo(120);
    assertThat(r.daysLeft()).isEqualTo(11);
    assertThat(r.suggestedQuantity()).isEqualTo(246); // 366 needed for 30 + 6 days, less 120
    assertThat(r.status()).isEqualTo(Status.LOW);
    assertThat(PurchaseSuggestionMath.packs(r.suggestedQuantity(), 10)).isEqualTo(25);
  }

  @Test
  void theSafetyMarginIsAFifthOfThePeriodAndAtLeastTwoDays() {
    assertThat(PurchaseSuggestionMath.safetyDays(7)).isEqualTo(2);
    assertThat(PurchaseSuggestionMath.safetyDays(15)).isEqualTo(3);
    assertThat(PurchaseSuggestionMath.safetyDays(30)).isEqualTo(6);
    assertThat(PurchaseSuggestionMath.safetyDays(1)).isEqualTo(2);
    assertThat(PurchaseSuggestionMath.safetyDays(60)).isEqualTo(12);
    assertThat(PurchaseSuggestionMath.safetyDays(90)).isEqualTo(18);
  }

  @Test
  void recentSalesCountMoreThanOldOnes() {
    Result rising = PurchaseSuggestionMath.suggest(new long[] {300, 150, 0}, FULL, 400, List.of(), 30);
    Result falling = PurchaseSuggestionMath.suggest(new long[] {0, 150, 300}, FULL, 400, List.of(), 30);

    assertThat(rising.dailySale()).isGreaterThan(falling.dailySale());
    assertThat(rising.suggestedQuantity()).isGreaterThan(falling.suggestedQuantity());
  }

  @Test
  void nothingOnTheShelfAndStillSellingIsOutOfStock() {
    Result r = PurchaseSuggestionMath.suggest(new long[] {60, 60, 60}, FULL, 400, List.of(), 7);

    assertThat(r.status()).isEqualTo(Status.OUT_OF_STOCK);
    assertThat(r.daysLeft()).isZero();
    assertThat(r.suggestedQuantity()).isEqualTo(18); // 2 a day for 7 + 2 days
  }

  @Test
  void enoughStockNeedsNothing() {
    Result r = PurchaseSuggestionMath.suggest(new long[] {30, 30, 30}, FULL, 400, List.of(lot(500)), 30);

    assertThat(r.status()).isEqualTo(Status.OK);
    assertThat(r.suggestedQuantity()).isZero();
  }

  @Test
  void aProductThatNeverSoldNeedsNothingHoweverLittleStockItHas() {
    Result r = PurchaseSuggestionMath.suggest(new long[] {0, 0, 0}, FULL, 400, List.of(), 30);

    assertThat(r.status()).isEqualTo(Status.OK);
    assertThat(r.dailySale()).isZero();
    assertThat(r.daysLeft()).isNull();
    assertThat(r.suggestedQuantity()).isZero();
  }

  @Test
  void aProductStockedLastWeekIsTooNewForANumber() {
    Result r = PurchaseSuggestionMath.suggest(new long[] {40, 0, 0}, new double[] {6, 0, 0}, 6, List.of(lot(10)), 30);

    assertThat(r.status()).isEqualTo(Status.TOO_NEW);
    assertThat(r.suggestedQuantity()).isNull();
  }

  @Test
  void aYoungProductIsAveragedOverTheDaysItHasBeenOnTheShelf() {
    // 40 days old: on the shelf for all 30 days of the newest block and 10 of the one before.
    Result r =
        PurchaseSuggestionMath.suggest(new long[] {90, 20, 0}, new double[] {30, 10, 0}, 40, List.of(), 30);

    assertThat(r.dailySale()).isCloseTo((3 * 90 + 2 * 20) / (3 * 30.0 + 2 * 10.0), within(1e-9));
    assertThat(r.status()).isEqualTo(Status.OUT_OF_STOCK);
    assertThat(r.outOfStockDays()).isZero();
  }

  @Test
  void daysOutOfStockAreLeftOutOfTheDailySale() {
    // 300 sold in each block, but in the newest block it was on the shelf for only 20 days.
    Result always = PurchaseSuggestionMath.suggest(new long[] {300, 300, 300}, FULL, 400, List.of(), 30);
    Result gap =
        PurchaseSuggestionMath.suggest(new long[] {300, 300, 300}, new double[] {20, 30, 30}, 400, List.of(), 30);

    assertThat(always.dailySale()).isCloseTo(10.0, within(1e-9));
    assertThat(gap.dailySale()).isCloseTo(1800 / 150.0, within(1e-9)); // 12 a day
    assertThat(gap.outOfStockDays()).isEqualTo(10);
    assertThat(gap.suggestedQuantity()).isGreaterThan(always.suggestedQuantity());
  }

  @Test
  void aProductHardlyEverOnTheShelfGetsNoNumber() {
    // Five days on the shelf in three months: 50 sold must not become "10 a day for 36 days".
    Result r = PurchaseSuggestionMath.suggest(new long[] {50, 0, 0}, new double[] {5, 0, 0}, 400, List.of(), 30);

    assertThat(r.status()).isEqualTo(Status.TOO_NEW);
    assertThat(r.suggestedQuantity()).isNull();
    assertThat(r.outOfStockDays()).isEqualTo(85);
  }

  @Test
  void aBlockThatSoldSomethingCountsForAtLeastOneDay() {
    assertThat(PurchaseSuggestionMath.dailySale(new long[] {30, 0, 0}, new double[] {0.04, 0, 0}))
        .isCloseTo(30.0, within(1e-9));
  }

  @Test
  void shelfDaysAreCountedPerBlockAndOverlapsOnlyOnce() {
    // Lot A: day 90 to day 40. Lot B: day 26 to now. Lot C overlaps A: day 70 to day 50.
    double[] days =
        PurchaseSuggestionMath.availableDaysByBlock(
            List.of(new Shelf(26, 0), new Shelf(70, 50), new Shelf(90, 40)));

    assertThat(days[0]).isCloseTo(26.0, within(1e-9)); // days 0-30: B
    assertThat(days[1]).isCloseTo(20.0, within(1e-9)); // days 30-60: A until day 40
    assertThat(days[2]).isCloseTo(30.0, within(1e-9)); // days 60-90: A
  }

  @Test
  void aShelfOlderThanTheLookBackCountsOnlyInsideIt() {
    double[] days = PurchaseSuggestionMath.availableDaysByBlock(List.of(new Shelf(400, 75)));

    assertThat(days).containsExactly(0, 0, 15);
    assertThat(PurchaseSuggestionMath.availableDaysByBlock(List.of())).containsExactly(0, 0, 0);
    assertThat(PurchaseSuggestionMath.availableDaysByBlock(List.of(new Shelf(10, 10)))).containsExactly(0, 0, 0);
  }

  @Test
  void expiredStockDoesNotCount() {
    Result r = PurchaseSuggestionMath.suggest(new long[] {30, 30, 30}, FULL, 400, List.of(lot(200, -1)), 30);

    assertThat(r.usableStock()).isZero();
    assertThat(r.status()).isEqualTo(Status.OUT_OF_STOCK);
  }

  @Test
  void aLotCountsOnlyForWhatSellsBeforeItExpires() {
    // 1 a day; 100 units expire in 10 days, so only 10 of them can sell.
    Result r = PurchaseSuggestionMath.suggest(new long[] {30, 30, 30}, FULL, 400, List.of(lot(100, 10)), 30);

    assertThat(r.usableStock()).isEqualTo(10);
    assertThat(r.suggestedQuantity()).isEqualTo(26); // 36 needed, 10 usable
  }

  @Test
  void lotsAreUsedEarliestExpiryFirst() {
    // 1 a day, lots given in the wrong order. Used by expiry: the lot expiring in 8 days sells 8 of
    // its 20 before it expires; the 5 expiring in 20 days then sell in full; the lot that never
    // expires counts in full.
    double usable =
        PurchaseSuggestionMath.usableStock(List.of(lot(50), lot(5, 20), lot(20, 8)), 1.0);

    assertThat(usable).isCloseTo(63.0, within(1e-9));
  }

  @Test
  void withoutSalesEveryUnexpiredLotCountsInFull() {
    assertThat(PurchaseSuggestionMath.usableStock(List.of(lot(40, 3), lot(10, -2), lot(5)), 0)).isEqualTo(45.0);
  }

  @Test
  void theTrendComparesTheLastMonthWithTheOneBeforePerShelfDay() {
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {360, 300, 0}, FULL)).isEqualTo(20);
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {150, 300, 0}, FULL)).isEqualTo(-50);
    // 200 sold in 20 shelf days is the same pace as 300 in 30
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {200, 300, 0}, new double[] {20, 30, 30})).isZero();
  }

  @Test
  void thereIsNoTrendFromAlmostNothing() {
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {50, 0, 0}, FULL)).isNull();
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {50, 40, 0}, new double[] {30, 3, 0})).isNull();
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {50, 40, 0}, new double[] {4, 30, 0})).isNull();
    assertThat(PurchaseSuggestionMath.trendPercent(new long[] {90000, 1, 0}, FULL)).isEqualTo(999);
  }

  @Test
  void packsRoundUpAndNeedAPackSize() {
    assertThat(PurchaseSuggestionMath.packs(246L, 10)).isEqualTo(25);
    assertThat(PurchaseSuggestionMath.packs(240L, 10)).isEqualTo(24);
    assertThat(PurchaseSuggestionMath.packs(246L, null)).isNull();
    assertThat(PurchaseSuggestionMath.packs(246L, 1)).isNull();
    assertThat(PurchaseSuggestionMath.packs(null, 10)).isNull();
  }
}
