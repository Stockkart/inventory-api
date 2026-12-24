package com.inventory.product.service.vertical;

import java.util.Locale;
import java.util.Set;

/**
 * Pure rules of recipe suggestions (spec Part 5): one ingredient between two of its counts, the
 * real use against what the recipes asked for, when that gap is worth showing, and the rounded new
 * amount for one recipe line. Whole base units throughout.
 */
final class RecipeSuggestions {

  /** Plates of dishes using the ingredient a window needs before its ratio means anything. */
  static final int MIN_PLATES = 20;

  /** A ratio this close to 1 (15%) is noise, not a wrong recipe; the edge itself is not shown. */
  static final int MAX_DEVIATION_PERCENT = 15;

  /** At or above this many g / ml an amount rounds to 5; below, to whole units. */
  static final int ROUND_TO_FIVE_FROM = 20;

  private static final Set<String> PIECES = Set.of("PCS", "PC", "PIECE", "PIECES");

  private RecipeSuggestions() {}

  /**
   * One ingredient between its opening and closing count.
   *
   * @param thrownAway waste typed in the window (what physically left)
   * @param directSales sold as itself, after customer returns that went back into stock
   * @param corrections approved stock corrections (positive = stock added)
   * @param expected what the recipes asked for: deducted + shortfall
   * @param plates menu lines sold whose portion or extras use it
   */
  record Window(long openingCounted, long closingCounted, long received, long thrownAway, long directSales,
      long vendorReturns, long corrections, long expected, long plates) {

    /** Real recipe use: opening + received ± corrections - closing - thrown away - direct sales - vendor returns. */
    long real() {
      return openingCounted + received + corrections - closingCounted - thrownAway - directSales - vendorReturns;
    }
  }

  /** Real use / expected; null when the recipes asked for nothing. */
  static Double ratio(Window w) {
    return w.expected() <= 0 ? null : (double) w.real() / w.expected();
  }

  /** At least {@link #MIN_PLATES} plates, some real use, and a gap over {@link #MAX_DEVIATION_PERCENT}. */
  static boolean worthShowing(Window w) {
    if (w.expected() <= 0 || w.real() <= 0 || w.plates() < MIN_PLATES) {
      return false;
    }
    // |real/expected - 1| > 15%, in whole numbers so 1.15 is exactly the edge
    return Math.abs(w.real() - w.expected()) * 100 > (long) MAX_DEVIATION_PERCENT * w.expected();
  }

  /** {@code current × ratio}: pieces to whole, g / ml to 5 (to whole below 20), never below 1. */
  static int suggested(int current, double ratio, String baseUnit) {
    boolean pieces = baseUnit != null && PIECES.contains(baseUnit.trim().toUpperCase(Locale.ROOT));
    int step = !pieces && current >= ROUND_TO_FIVE_FROM ? 5 : 1;
    long rounded = Math.round(current * ratio / step) * step;
    return (int) Math.max(1, Math.min(CafeRecipeService.MAX_QUANTITY, rounded));
  }

  /** The card's warning when one ingredient is in several recipes; null for one. */
  static String sharedNote(String name, int recipes) {
    return recipes > 1 ? name + " is used in " + recipes + " recipes; the gap may come from any of them" : null;
  }
}
