package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.product.service.PurchaseSuggestionMath.LotStock;
import com.inventory.product.service.PurchaseSuggestionMath.Result;
import com.inventory.product.service.PurchaseSuggestionMath.Shelf;
import com.inventory.product.service.PurchaseSuggestionMath.Status;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.DoubleRange;
import net.jqwik.api.constraints.IntRange;

/** Whatever a shop's sales and stock look like, the suggestion stays sane. */
class PurchaseSuggestionMathProperties {

  /** On the shelf every day of the look-back. */
  private static final double[] FULL = {30, 30, 30};

  @Provide
  Arbitrary<double[]> available() {
    Arbitrary<Double> block = Arbitraries.doubles().between(0, 30);
    return Combinators.combine(block, block, block).as((a, b, c) -> new double[] {a, b, c});
  }

  @Provide
  Arbitrary<List<Shelf>> shelves() {
    Arbitrary<Shelf> shelf =
        Combinators.combine(Arbitraries.doubles().between(0, 200), Arbitraries.doubles().between(0, 200))
            .as((a, b) -> new Shelf(Math.max(a, b), Math.min(a, b)));
    return shelf.list().ofMaxSize(8);
  }

  @Provide
  Arbitrary<long[]> sold() {
    Arbitrary<Long> block = Arbitraries.longs().between(0, 20_000);
    return Combinators.combine(block, block, block).as((a, b, c) -> new long[] {a, b, c});
  }

  @Provide
  Arbitrary<List<LotStock>> lots() {
    Arbitrary<Double> expiry = Arbitraries.doubles().between(-30, 400).injectNull(0.4);
    Arbitrary<LotStock> lot =
        Combinators.combine(Arbitraries.longs().between(0, 5_000), expiry).as(LotStock::new);
    return lot.list().ofMaxSize(6);
  }

  @Provide
  Arbitrary<Integer> cover() {
    return Arbitraries.integers()
        .between(PurchaseSuggestionMath.MIN_COVER_DAYS, PurchaseSuggestionMath.MAX_COVER_DAYS);
  }

  private static long total(List<LotStock> lots) {
    return lots.stream().mapToLong(LotStock::quantity).sum();
  }

  @Property
  void quantitiesAreNeverNegativeAndUsableStockNeverExceedsWhatIsOnTheShelf(
      @ForAll("sold") long[] sold,
      @ForAll("available") double[] available,
      @ForAll @DoubleRange(min = 0, max = 500) double ageDays,
      @ForAll("lots") List<LotStock> lots,
      @ForAll("cover") int cover) {
    Result r = PurchaseSuggestionMath.suggest(sold, available, ageDays, lots, cover);

    assertTrue(r.dailySale() >= 0);
    assertTrue(r.usableStock() >= 0);
    assertTrue(r.usableStock() <= total(lots));
    assertTrue(r.daysLeft() == null || r.daysLeft() >= 0);
    assertTrue(r.suggestedQuantity() == null || r.suggestedQuantity() >= 0);
  }

  @Property
  void theStatusAgreesWithTheNumbers(
      @ForAll("sold") long[] sold,
      @ForAll("available") double[] available,
      @ForAll @DoubleRange(min = 0, max = 500) double ageDays,
      @ForAll("lots") List<LotStock> lots,
      @ForAll("cover") int cover) {
    Result r = PurchaseSuggestionMath.suggest(sold, available, ageDays, lots, cover);

    switch (r.status()) {
      case TOO_NEW -> assertEquals(null, r.suggestedQuantity());
      case OK -> assertEquals(0L, r.suggestedQuantity());
      case OUT_OF_STOCK -> {
        assertEquals(0L, r.usableStock());
        assertTrue(r.suggestedQuantity() > 0);
      }
      case LOW -> {
        assertTrue(r.usableStock() > 0);
        assertTrue(r.suggestedQuantity() > 0);
      }
    }
    if (sold[0] + sold[1] + sold[2] == 0) {
      assertEquals(Status.OK, r.status());
    }
  }

  @Property
  void whatIsBoughtPlusWhatIsUsableCoversThePeriodAndItsMargin(
      @ForAll("sold") long[] sold, @ForAll("lots") List<LotStock> lots, @ForAll("cover") int cover) {
    Result r = PurchaseSuggestionMath.suggest(sold, FULL, 400, lots, cover);

    double needed = r.dailySale() * (cover + PurchaseSuggestionMath.safetyDays(cover));
    assertTrue(r.usableStock() + r.suggestedQuantity() >= needed - 1e-6);
    // and not a whole unit more than needed, unless the shelf already holds more
    assertTrue(r.suggestedQuantity() == 0 || r.usableStock() + r.suggestedQuantity() < needed + 1);
  }

  @Property
  void moreStockThatDoesNotExpireNeverRaisesTheSuggestion(
      @ForAll("sold") long[] sold,
      @ForAll("lots") List<LotStock> lots,
      @ForAll @IntRange(min = 1, max = 5_000) int extra,
      @ForAll("cover") int cover) {
    List<LotStock> more = new ArrayList<>(lots);
    more.add(new LotStock(extra, null));

    long before = PurchaseSuggestionMath.suggest(sold, FULL, 400, lots, cover).suggestedQuantity();
    long after = PurchaseSuggestionMath.suggest(sold, FULL, 400, more, cover).suggestedQuantity();
    assertTrue(after <= before);
  }

  @Property
  void aLongerPeriodNeverLowersTheSuggestion(
      @ForAll("sold") long[] sold,
      @ForAll("lots") List<LotStock> lots,
      @ForAll("cover") int oneCover,
      @ForAll("cover") int otherCover) {
    int shorter = Math.min(oneCover, otherCover);
    int longer = Math.max(oneCover, otherCover);

    assertTrue(PurchaseSuggestionMath.safetyDays(shorter) <= PurchaseSuggestionMath.safetyDays(longer));
    assertTrue(
        PurchaseSuggestionMath.suggest(sold, FULL, 400, lots, shorter).suggestedQuantity()
            <= PurchaseSuggestionMath.suggest(sold, FULL, 400, lots, longer).suggestedQuantity());
  }

  @Property
  void shelfDaysNeverExceedABlockAndNeverDropWhenALotIsAdded(
      @ForAll("shelves") List<Shelf> shelves,
      @ForAll @DoubleRange(min = 0, max = 200) double from,
      @ForAll @DoubleRange(min = 0, max = 200) double to) {
    double[] before = PurchaseSuggestionMath.availableDaysByBlock(shelves);
    List<Shelf> more = new ArrayList<>(shelves);
    more.add(new Shelf(Math.max(from, to), Math.min(from, to)));
    double[] after = PurchaseSuggestionMath.availableDaysByBlock(more);
    List<Shelf> reversed = new ArrayList<>(more);
    java.util.Collections.reverse(reversed);
    double[] afterReversed = PurchaseSuggestionMath.availableDaysByBlock(reversed);

    for (int i = 0; i < before.length; i++) {
      assertTrue(before[i] >= 0 && before[i] <= 30 + 1e-9);
      assertTrue(after[i] <= 30 + 1e-9);
      assertTrue(after[i] >= before[i] - 1e-9);
      assertEquals(after[i], afterReversed[i], 1e-9);
    }
  }

  @Property
  void fewerDaysOnTheShelfNeverLowersTheDailySale(
      @ForAll("sold") long[] sold, @ForAll("available") double[] available) {
    assertTrue(
        PurchaseSuggestionMath.dailySale(sold, available) >= PurchaseSuggestionMath.dailySale(sold, FULL) - 1e-9);
  }

  @Property
  void theOrderOfTheLotsDoesNotMatter(
      @ForAll("sold") long[] sold, @ForAll("lots") List<LotStock> lots, @ForAll("cover") int cover) {
    List<LotStock> reversed = new ArrayList<>(lots);
    java.util.Collections.reverse(reversed);

    assertEquals(
        PurchaseSuggestionMath.suggest(sold, FULL, 400, lots, cover),
        PurchaseSuggestionMath.suggest(sold, FULL, 400, reversed, cover));
  }
}
