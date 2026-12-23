package com.inventory.product.service.vertical;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Which dishes carry the Bestseller mark. Pure, so the rule is tested without a database.
 *
 * <p>A dish needs at least {@value #MIN_PLATES} plates in the window to count at all. Of those, the
 * top fifth by plates (rounded up, at least one) are bestsellers; dishes tied with the last one
 * in are all in, unless every qualifying dish is tied (then none is marked). A shop with too few sales gets no marks, never marks on everything.
 */
public final class BestsellerCut {

  static final long MIN_PLATES = 3;
  private static final double TOP_SHARE = 0.2;

  private BestsellerCut() {}

  /** @param platesByMenuItemId plates sold per menu item over the window */
  public static Set<String> pick(Map<String, Long> platesByMenuItemId) {
    long[] sorted =
        platesByMenuItemId.values().stream()
            .filter(plates -> plates != null && plates >= MIN_PLATES)
            .mapToLong(Long::longValue)
            .sorted()
            .toArray();
    if (sorted.length == 0) {
      return Set.of();
    }
    int take = Math.max(1, (int) Math.ceil(sorted.length * TOP_SHARE));
    long line = sorted[sorted.length - take];
    if (sorted.length > 1 && line == sorted[0]) {
      return Set.of(); // everyone tied at the bottom: marking all of them would mark nothing special
    }
    Set<String> out = new HashSet<>();
    platesByMenuItemId.forEach(
        (id, plates) -> {
          if (plates != null && plates >= MIN_PLATES && plates >= line) {
            out.add(id);
          }
        });
    return out;
  }
}
