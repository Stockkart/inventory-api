package com.inventory.product.service;

import java.util.Comparator;
import java.util.List;

/**
 * The arithmetic behind the Restock page: how fast a product sells, how much of its stock can
 * still be sold, how long that lasts and how many to order. Pure functions over plain numbers, so
 * every rule can be tested without a database.
 *
 * <p>All quantities are in the product's base unit. Days are plain 24-hour days.
 */
public final class PurchaseSuggestionMath {

  /** How far back sales are read. */
  public static final int LOOKBACK_DAYS = 90;

  /** The look-back is cut into blocks of this many days; block 0 is the newest. */
  public static final int BLOCK_DAYS = 30;

  /** Weight of each block, newest first: recent sales say more about next month than old ones. */
  static final int[] BLOCK_WEIGHTS = {3, 2, 1};

  /** The look-back as 7-day weeks, for the sales chart; week 0 is the newest (the 13th is 6 days). */
  public static final int WEEKS = 13;

  /** Days in one week of the sales chart. */
  public static final int WEEK_DAYS = 7;

  /** A product first stocked fewer days ago than this has too little history for a number. */
  public static final int MIN_HISTORY_DAYS = 14;

  /**
   * A product on the shelf for fewer days than this out of the look-back has too little history
   * too: a few good days would be stretched over the whole period.
   */
  public static final int MIN_AVAILABLE_DAYS = 7;

  /** Shortest period the owner may ask to cover. */
  public static final int MIN_COVER_DAYS = 1;

  /**
   * Longest period the owner may ask to cover: as far ahead as sales are read back. Past that the
   * suggestion would rest on less history than the period it plans for.
   */
  public static final int MAX_COVER_DAYS = LOOKBACK_DAYS;

  /** The period used when none is asked for. */
  public static final int DEFAULT_COVER_DAYS = 30;

  private PurchaseSuggestionMath() {}

  public enum Status {
    /** Nothing sellable on the shelf and the product still sells. */
    OUT_OF_STOCK,
    /** Sellable stock runs out before the period (plus margin) ends. */
    LOW,
    /** Too little history (new, or hardly ever on the shelf): shown without a number. */
    TOO_NEW,
    /** Enough stock, or no sales to plan for. Not listed. */
    OK
  }

  /**
   * One lot's stock.
   *
   * @param quantity base units on the shelf
   * @param daysToExpiry days until it expires, counted from now; null when it does not expire
   */
  public record LotStock(long quantity, Double daysToExpiry) {}

  /**
   * A stretch of time one lot was on the shelf, in days before now: from the day it was received
   * to the day it ran out (its last sale), or to now when it still has stock.
   *
   * @param fromDaysAgo when it arrived
   * @param toDaysAgo when it ran out; 0 for now
   */
  public record Shelf(double fromDaysAgo, double toDaysAgo) {}

  /**
   * @param dailySale weighted base units sold per day; 0 when nothing sold
   * @param usableStock stock that can sell before it expires, rounded down
   * @param daysLeft whole days the usable stock lasts; null when nothing sells
   * @param suggestedQuantity base units to buy; 0 when none is needed, null for {@link Status#TOO_NEW}
   * @param outOfStockDays whole days of the look-back, since the product was first stocked, on which
   *     no lot of it was on the shelf
   */
  public record Result(
      Status status, double dailySale, long usableStock, Integer daysLeft, Long suggestedQuantity, int outOfStockDays) {}

  /** Extra days of stock on top of the period: a fifth of it, at least two (7→2, 15→3, 30→6, 90→18). */
  public static int safetyDays(int coverDays) {
    return Math.max(2, (int) Math.ceil(coverDays / 5.0));
  }

  /**
   * Days in each 30-day block (newest first) on which at least one lot was on the shelf. Stretches
   * that overlap are counted once.
   */
  public static double[] availableDaysByBlock(List<Shelf> shelves) {
    List<Shelf> byStart =
        shelves.stream()
            .filter(shelf -> shelf.fromDaysAgo() > shelf.toDaysAgo())
            .sorted(Comparator.comparingDouble(Shelf::fromDaysAgo).reversed())
            .toList();
    double[] days = new double[BLOCK_WEIGHTS.length];
    double coveredDownTo = Double.POSITIVE_INFINITY; // days ago; everything older is already counted
    for (Shelf shelf : byStart) {
      double from = Math.min(Math.min(shelf.fromDaysAgo(), coveredDownTo), LOOKBACK_DAYS);
      double to = Math.max(shelf.toDaysAgo(), 0);
      for (int i = 0; i < days.length && from > to; i++) {
        double blockNewest = (double) i * BLOCK_DAYS;
        double blockOldest = blockNewest + BLOCK_DAYS;
        days[i] += Math.max(0, Math.min(from, blockOldest) - Math.max(to, blockNewest));
      }
      coveredDownTo = Math.min(coveredDownTo, to);
    }
    return days;
  }

  /**
   * Weighted units sold per day the product was on the shelf. Days it was out of stock are left
   * out, so a product that ran out for two weeks is not read as a slow seller. A block that sold
   * something counts for at least one day.
   *
   * @param soldByBlock base units sold in each block, newest first
   * @param availableByBlock from {@link #availableDaysByBlock}
   */
  static double dailySale(long[] soldByBlock, double[] availableByBlock) {
    double weightedUnits = 0;
    double weightedDays = 0;
    for (int i = 0; i < BLOCK_WEIGHTS.length; i++) {
      long sold = Math.max(0, soldByBlock[i]);
      double available = Math.max(0, Math.min(BLOCK_DAYS, availableByBlock[i]));
      if (sold > 0) {
        available = Math.max(1, available);
      }
      weightedUnits += BLOCK_WEIGHTS[i] * (double) sold;
      weightedDays += BLOCK_WEIGHTS[i] * available;
    }
    return weightedDays <= 0 ? 0 : weightedUnits / weightedDays;
  }

  /**
   * Stock that can be sold before it expires. Lots are used earliest expiry first; each one counts
   * only for what sells, at {@code dailySale}, between the day the earlier lots run out and its own
   * expiry. Expired lots count for nothing. When nothing sells, every unexpired lot counts in full.
   */
  static double usableStock(List<LotStock> lots, double dailySale) {
    List<LotStock> byExpiry =
        lots.stream()
            .filter(lot -> lot.quantity() > 0)
            .sorted(Comparator.comparing(LotStock::daysToExpiry, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
    double usable = 0;
    double daysUsed = 0;
    for (LotStock lot : byExpiry) {
      double sellable = lot.quantity();
      if (lot.daysToExpiry() != null) {
        if (lot.daysToExpiry() <= 0) {
          continue;
        }
        if (dailySale > 0) {
          sellable = Math.min(sellable, Math.max(0, (lot.daysToExpiry() - daysUsed) * dailySale));
        }
      }
      usable += sellable;
      if (dailySale > 0) {
        daysUsed += sellable / dailySale;
      }
    }
    return usable;
  }

  /**
   * The suggestion for one product.
   *
   * @param soldByBlock base units sold in each 30-day block, newest first (three blocks)
   * @param availableByBlock days it was on the shelf in each block, from {@link #availableDaysByBlock}
   * @param ageDays days since the product was first stocked
   * @param lots the product's lots with stock
   * @param coverDays days of sales the order should cover
   */
  public static Result suggest(
      long[] soldByBlock, double[] availableByBlock, double ageDays, List<LotStock> lots, int coverDays) {
    double available = 0;
    for (double days : availableByBlock) {
      available += Math.max(0, Math.min(BLOCK_DAYS, days));
    }
    double window = Math.min(LOOKBACK_DAYS, Math.max(0, ageDays));
    int outOfStockDays = (int) Math.max(0, Math.round(window - available));

    double rate = dailySale(soldByBlock, availableByBlock);
    long usable = (long) Math.floor(usableStock(lots, rate) + 1e-9);
    if (rate <= 0) {
      return new Result(Status.OK, 0, usable, null, 0L, outOfStockDays);
    }
    int daysLeft = (int) Math.min(Integer.MAX_VALUE, Math.floor(usable / rate + 1e-9));
    if (ageDays < MIN_HISTORY_DAYS || available < MIN_AVAILABLE_DAYS) {
      return new Result(Status.TOO_NEW, rate, usable, daysLeft, null, outOfStockDays);
    }
    long needed = (long) Math.ceil(rate * (coverDays + safetyDays(coverDays)) - 1e-9);
    long toBuy = Math.max(0, needed - usable);
    Status status = toBuy == 0 ? Status.OK : usable == 0 ? Status.OUT_OF_STOCK : Status.LOW;
    return new Result(status, rate, usable, daysLeft, toBuy, outOfStockDays);
  }

  /**
   * How much faster (positive) or slower (negative) the product sold per shelf day in the newest
   * 30 days than in the 30 before, in percent. Null when either month has under a week on the shelf
   * or the earlier one sold nothing: a change measured from almost nothing means nothing.
   */
  public static Integer trendPercent(long[] soldByBlock, double[] availableByBlock) {
    if (availableByBlock[0] < MIN_AVAILABLE_DAYS || availableByBlock[1] < MIN_AVAILABLE_DAYS || soldByBlock[1] <= 0) {
      return null;
    }
    double latest = Math.max(0, soldByBlock[0]) / Math.min(BLOCK_DAYS, availableByBlock[0]);
    double earlier = soldByBlock[1] / Math.min(BLOCK_DAYS, availableByBlock[1]);
    return (int) Math.max(-100, Math.min(999, Math.round((latest - earlier) / earlier * 100)));
  }

  /**
   * {@code amount} spread evenly over the days from {@code fromDaysAgo} to {@code toDaysAgo}, as
   * the share in each bucket of {@code bucketDays} days (bucket 0 the newest). Only the part inside
   * the look-back counts. Shares are rounded on their running total, so the buckets add up to the
   * rounded in-window share. When {@code fromDaysAgo <= toDaysAgo} it all lands on {@code toDaysAgo}.
   * A stock count's loss built up since the previous count: booked on the count day alone it would
   * read as one false spike.
   */
  public static long[] spread(long amount, double fromDaysAgo, double toDaysAgo, int bucketDays, int buckets) {
    long[] out = new long[buckets];
    double end = Math.min(LOOKBACK_DAYS, (double) bucketDays * buckets);
    double to = Math.max(0, toDaysAgo);
    if (fromDaysAgo <= to) {
      if (to < end) {
        out[(int) (to / bucketDays)] = amount;
      }
      return out;
    }
    double length = fromDaysAgo - to;
    double covered = 0;
    long booked = 0;
    for (int i = 0; i < buckets; i++) {
      covered += Math.max(0, Math.min(Math.min(fromDaysAgo, end), (i + 1.0) * bucketDays) - Math.max(to, (double) i * bucketDays));
      long total = Math.round(amount * covered / length);
      out[i] = total - booked;
      booked = total;
    }
    return out;
  }

  /** Packs to order for {@code quantity} base units, rounded up; null when the product has no pack size. */
  public static Long packs(Long quantity, Integer packSize) {
    if (quantity == null || packSize == null || packSize <= 1) {
      return null;
    }
    return (quantity + packSize - 1) / packSize;
  }
}
