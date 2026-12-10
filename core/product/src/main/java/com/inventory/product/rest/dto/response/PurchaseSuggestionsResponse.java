package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The Restock page: products that need ordering to cover the next {@code coverDays} days,
 * most urgent first, plus products too new to judge.
 *
 * @param coverDays days of sales the suggestion covers, as asked for
 * @param safetyDays extra days of stock added on top as a margin
 * @param lookbackDays days of past sales the daily sale is based on
 * @param counts how many products are in each state, before the row limit
 * @param items the rows, at most the service's row limit
 */
public record PurchaseSuggestionsResponse(
    int coverDays, int safetyDays, int lookbackDays, Counts counts, List<Item> items) {

  /**
   * @param toBuy products with a quantity to buy (out of stock included)
   * @param outOfStock of those, products with nothing sellable on the shelf
   * @param tooNew products stocked too recently for a number
   */
  public record Counts(int toBuy, int outOfStock, int tooNew) {}

  /**
   * One product. Quantities are in {@code baseUnit}.
   *
   * @param baseUnitLabel the base unit's name for the screen (e.g. TABLETS); the code when unknown
   * @param status OUT_OF_STOCK, LOW or TOO_NEW (too little history for a number)
   * @param packUnit the pack the product is bought in, when it has one
   * @param packUnitLabel the pack's name for the screen (e.g. PACKS)
   * @param packSize base units in one pack, when it has one
   * @param soldLast30 base units sold in the last 30 days
   * @param soldLast90 base units sold in the last 90 days
   * @param dailySale weighted base units sold per day, two decimals
   * @param stock base units on the shelf, expired lots included
   * @param usableStock base units that can sell before they expire
   * @param daysLeft whole days the usable stock lasts
   * @param outOfStockDays days of the last 90, since the product was first stocked, on which none
   *     of it was on the shelf; those days are left out of {@code dailySale}
   * @param suggestedQuantity base units to buy; null for TOO_NEW
   * @param suggestedPacks packs to buy, rounded up; null without a pack size or a quantity
   * @param vendorId who the product was last bought from; null when not known
   * @param vendorName that vendor's name
   * @param unitCost what one pack (or one base unit, without packs) cost on the last purchase,
   *     after scheme and discount; null when not known
   * @param estimatedCost {@code unitCost} times the packs (or units) to buy; null without either
   * @param trendPercent how much faster (positive) or slower the product sold in the last 30 days
   *     than in the 30 before, per day on the shelf; null when there is too little to compare
   * @param weeklySales base units sold in each of the last 13 weeks, oldest first, refunds taken off
   * @param lots the lots that hold stock, earliest expiry first (at most ten)
   */
  public record Item(
      String productId,
      String name,
      String companyName,
      String barcode,
      String baseUnit,
      String baseUnitLabel,
      String packUnit,
      String packUnitLabel,
      Integer packSize,
      String status,
      long soldLast30,
      long soldLast90,
      double dailySale,
      long stock,
      long usableStock,
      Integer daysLeft,
      int outOfStockDays,
      Long suggestedQuantity,
      Long suggestedPacks,
      String vendorId,
      String vendorName,
      BigDecimal unitCost,
      BigDecimal estimatedCost,
      Integer trendPercent,
      List<Long> weeklySales,
      List<Lot> lots) {}

  /**
   * One lot of a product that holds stock.
   *
   * @param batchNo the batch number printed on it; null when none was entered
   * @param quantity base units on the shelf
   * @param expiryDate when it expires; null when it does not
   * @param receivedAt when it was stocked
   */
  public record Lot(String batchNo, long quantity, Instant expiryDate, Instant receivedAt) {}
}
