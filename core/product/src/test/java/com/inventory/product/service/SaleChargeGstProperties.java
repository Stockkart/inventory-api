package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ChargeGstMode;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.api.SaleChargeGst;
import com.inventory.product.utils.SaleChargeLines;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** GST on a sale's charges never loses or invents money, and a bill without them is untouched. */
class SaleChargeGstProperties {

  record Item(int qty, int pricePaise, String halfRate) {}

  @Provide
  Arbitrary<List<Item>> items() {
    Arbitrary<Item> item = Combinators.combine(
        Arbitraries.integers().between(1, 50),
        Arbitraries.integers().between(0, 500_000),
        Arbitraries.of("0", "2.5", "6", "9", "14", "20"))
        .as(Item::new);
    return item.list().ofMinSize(0).ofMaxSize(8);
  }

  @Provide
  Arbitrary<ChargeGst> choice() {
    return Arbitraries.of(
        null, ChargeGst.none(), ChargeGst.offInvoice(), ChargeGst.itemRates(), ChargeGst.fixed(5),
        ChargeGst.fixed(12), ChargeGst.fixed(18), ChargeGst.fixed(28), ChargeGst.fixed(40));
  }

  private static List<PurchaseItem> lines(List<Item> items) {
    List<PurchaseItem> out = new ArrayList<>();
    for (Item it : items) {
      PurchaseItem line = new PurchaseItem();
      line.setHsn("1902");
      line.setPriceToRetail(BigDecimal.valueOf(it.pricePaise(), 2));
      line.setMaximumRetailPrice(BigDecimal.valueOf(it.pricePaise(), 2).add(BigDecimal.ONE));
      line.setQuantity(BigDecimal.valueOf(it.qty()));
      line.setCgst(it.halfRate());
      line.setSgst(it.halfRate());
      out.add(line);
    }
    return out;
  }

  @Property
  void atTheItemsRatesTheSharesAddUpToTheChargeAndNoneIsNegative(
      @ForAll("items") List<Item> items,
      @ForAll @IntRange(min = 1, max = 10_000_000) int chargePaise,
      @ForAll boolean interstate) {
    List<PurchaseItem> lines = lines(items);
    BigDecimal charge = BigDecimal.valueOf(chargePaise, 2);
    SaleChargeGst.Result r = SaleChargeGst.compute(SaleChargeLines.of(lines), true, interstate, charge,
        ChargeGst.itemRates(), null, null);
    boolean anyValue = items.stream().anyMatch(i -> i.pricePaise() > 0);
    BigDecimal shared = r.lines().stream().map(SaleChargeGst.Line::taxable)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    r.lines().forEach(l -> assertTrue(l.taxable().signum() >= 0));
    if (anyValue) {
      assertEquals(0, shared.compareTo(charge), "shares " + r.lines() + " for " + charge);
    } else {
      assertTrue(r.isEmpty());
    }
    if (interstate) {
      assertEquals(0, r.cgst().signum());
      assertEquals(0, r.sgst().signum());
    } else {
      assertEquals(0, r.igst().signum());
    }
  }

  @Property
  void theTaxIsTheSumOfTheLinesAndZeroChargesGiveNothing(
      @ForAll("items") List<Item> items,
      @ForAll @IntRange(min = 0, max = 10_000_000) int deliveryPaise,
      @ForAll @IntRange(min = 0, max = 10_000_000) int otherPaise,
      @ForAll("choice") ChargeGst delivery,
      @ForAll("choice") ChargeGst other,
      @ForAll boolean interstate) {
    SaleChargeGst.Result r = SaleChargeGst.compute(SaleChargeLines.of(lines(items)), true, interstate,
        BigDecimal.valueOf(deliveryPaise, 2), delivery, BigDecimal.valueOf(otherPaise, 2), other);
    BigDecimal lineTax = r.lines().stream().map(SaleChargeGst.Line::tax)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertEquals(0, lineTax.compareTo(r.tax()));
    if (deliveryPaise == 0 && otherPaise == 0) {
      assertTrue(r.isEmpty());
    }
    boolean deliveryTaxed = deliveryPaise > 0 && ChargeGst.modeOf(delivery) != ChargeGstMode.NONE
        && ChargeGst.modeOf(delivery) != ChargeGstMode.OFF_INVOICE;
    boolean otherTaxed = otherPaise > 0 && ChargeGst.modeOf(other) != ChargeGstMode.NONE
        && ChargeGst.modeOf(other) != ChargeGstMode.OFF_INVOICE;
    if (!deliveryTaxed && !otherTaxed) {
      assertTrue(r.isEmpty(), "no choice means no lines");
    }
    // A fixed-rate charge is always exactly one line.
    if (otherPaise > 0 && ChargeGst.modeOf(other) == ChargeGstMode.FIXED) {
      assertEquals(1, r.lines().stream().filter(l -> l.kind() == SaleChargeGst.Kind.OTHER).count());
    }
  }
}
