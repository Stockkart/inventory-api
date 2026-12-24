package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.Inventory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which lot an ingredient is taken from: earliest expiry first, lots without expiry after those
 * with one, then earliest received (received date, else created), then id. The cafe sells direct
 * stock by the exact lot its menu placement names, so there is no older order to match; this is
 * the one order for recipe use, throw-away and counts.
 */
public final class IngredientLots {

  /** Base units taken from one lot. */
  public record Take(String lotId, int quantity) {}

  /** What was taken, from where, and how much was missing. */
  public record Allocation(List<Take> takes, int deducted, int shortfall) {}

  private IngredientLots() {}

  public static Comparator<Inventory> consumptionOrder() {
    return Comparator.comparing(Inventory::getExpiryDate, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
        .thenComparing(IngredientLots::received, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
        .thenComparing(Inventory::getId, Comparator.nullsLast(Comparator.<String>naturalOrder()));
  }

  /** Takes {@code needed} base units from {@code lots} in {@link #consumptionOrder}; never below 0. */
  public static Allocation allocate(List<Inventory> lots, int needed) {
    List<Inventory> ordered = new ArrayList<>(lots);
    ordered.sort(consumptionOrder());
    List<Take> takes = new ArrayList<>();
    int left = Math.max(0, needed);
    for (Inventory lot : ordered) {
      if (left == 0) {
        break;
      }
      int stock = lot.getCurrentBaseCount() == null ? 0 : lot.getCurrentBaseCount();
      if (stock <= 0) {
        continue;
      }
      int take = Math.min(stock, left);
      takes.add(new Take(lot.getId(), take));
      left -= take;
    }
    return new Allocation(takes, Math.max(0, needed) - left, left);
  }

  /**
   * Where a count puts extra stock it found: the first lot in {@link #consumptionOrder} that still
   * has stock (what is on the shelf), else the newest lot (latest received); null with no lot.
   */
  public static Inventory forFoundStock(List<Inventory> lots) {
    return lots.stream()
        .filter(l -> l.getCurrentBaseCount() != null && l.getCurrentBaseCount() > 0)
        .min(consumptionOrder())
        .orElseGet(() -> lots.stream()
            .max(Comparator.comparing(IngredientLots::received, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
                .thenComparing(Inventory::getId, Comparator.nullsFirst(Comparator.<String>naturalOrder())))
            .orElse(null));
  }

  private static Instant received(Inventory lot) {
    return lot.getReceivedDate() != null ? lot.getReceivedDate() : lot.getCreatedAt();
  }
}
