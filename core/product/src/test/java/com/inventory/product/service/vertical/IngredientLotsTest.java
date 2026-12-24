package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.product.domain.model.Inventory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class IngredientLotsTest {

  static Inventory lot(String id, Integer current, String expiry, String received) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setCurrentBaseCount(current);
    lot.setExpiryDate(expiry == null ? null : Instant.parse(expiry + "T00:00:00Z"));
    lot.setReceivedDate(received == null ? null : Instant.parse(received + "T00:00:00Z"));
    return lot;
  }

  @Test
  void earliestExpiryFirstThenNoExpiryByReceived() {
    List<Inventory> lots = new ArrayList<>(List.of(
        lot("no-expiry-new", 5, null, "2026-12-20"),
        lot("late", 5, "2027-03-01", "2026-12-01"),
        lot("no-expiry-old", 5, null, "2026-12-01"),
        lot("early", 5, "2027-01-01", "2026-12-22")));

    lots.sort(IngredientLots.consumptionOrder());

    assertEquals(
        List.of("early", "late", "no-expiry-old", "no-expiry-new"),
        lots.stream().map(Inventory::getId).toList());
  }

  @Test
  void receivedFallsBackToCreatedAt() {
    Inventory older = lot("older", 5, null, null);
    older.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    Inventory newer = lot("newer", 5, null, null);
    newer.setCreatedAt(Instant.parse("2026-06-01T00:00:00Z"));
    List<Inventory> lots = new ArrayList<>(List.of(newer, older));

    lots.sort(IngredientLots.consumptionOrder());

    assertEquals("older", lots.get(0).getId());
  }

  @Test
  void takesFromTheFirstLotThenTheNext() {
    IngredientLots.Allocation a = IngredientLots.allocate(
        List.of(lot("b", 300, "2027-02-01", null), lot("a", 200, "2027-01-01", null)), 350);

    assertEquals(350, a.deducted());
    assertEquals(0, a.shortfall());
    assertEquals(List.of(new IngredientLots.Take("a", 200), new IngredientLots.Take("b", 150)), a.takes());
  }

  @Test
  void shortStockEmptiesTheLotsAndRecordsTheShortfall() {
    IngredientLots.Allocation a = IngredientLots.allocate(List.of(lot("a", 1000, null, null)), 1300);

    assertEquals(1000, a.deducted());
    assertEquals(300, a.shortfall());
    assertEquals(List.of(new IngredientLots.Take("a", 1000)), a.takes());
  }

  @Test
  void emptyAndLegacyLotsAreSkipped() {
    IngredientLots.Allocation a = IngredientLots.allocate(
        List.of(lot("empty", 0, null, null), lot("legacy", null, null, null), lot("neg", -4, null, null)), 10);

    assertEquals(0, a.deducted());
    assertEquals(10, a.shortfall());
    assertEquals(List.of(), a.takes());
  }
}
