package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ChargeGstMode;
import com.inventory.common.constants.PurchaseTaxTreatment;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import com.inventory.product.utils.PurchaseTaxBasis;
import com.inventory.product.utils.PurchaseTaxBasisResolver;
import com.inventory.product.utils.PurchaseTaxBasis.ChargeKind;
import com.inventory.product.utils.PurchaseTaxBasis.ChargeLine;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** GST on charges never loses or invents money, and leaves a bill without it as it was. */
class ChargeGstProperties {

  record Item(int count, int costPaise, String halfRate) {}

  @Provide
  Arbitrary<List<Item>> items() {
    Arbitrary<Item> item = Combinators.combine(
        Arbitraries.integers().between(1, 50),
        Arbitraries.integers().between(0, 500_000),
        Arbitraries.of("0", "2.5", "6", "9", "14", "20"))
        .as(Item::new);
    return item.list().ofMinSize(1).ofMaxSize(8);
  }

  @Provide
  Arbitrary<ChargeGst> choice() {
    return Arbitraries.of(
        null, ChargeGst.none(), ChargeGst.offInvoice(), ChargeGst.itemRates(), ChargeGst.fixed(5),
        ChargeGst.fixed(12), ChargeGst.fixed(18), ChargeGst.fixed(28), ChargeGst.fixed(40));
  }

  private static VendorPurchaseInvoice invoice(List<Item> items, Map<String, PricingView> pricing) {
    List<VendorPurchaseInvoiceLine> lines = new ArrayList<>();
    for (Item item : items) {
      String id = "inv-" + lines.size();
      BigDecimal cost = BigDecimal.valueOf(item.costPaise(), 2);
      VendorPurchaseInvoiceLine line = new VendorPurchaseInvoiceLine();
      line.setLineIndex(lines.size());
      line.setCount(item.count());
      line.setCostPrice(cost);
      line.setInventoryId(id);
      lines.add(line);
      pricing.put(id, PricingView.builder().costPrice(cost)
          .cgst(item.halfRate()).sgst(item.halfRate()).build());
    }
    VendorPurchaseInvoice invoice = new VendorPurchaseInvoice();
    invoice.setLines(lines);
    return invoice;
  }

  @Property
  void itemsRateSharesAddUpToTheCharge(
      @ForAll("items") List<Item> items,
      @ForAll @IntRange(min = 1, max = 10_000_000) int chargePaise,
      @ForAll boolean interstate) {
    Map<String, PricingView> pricing = new HashMap<>();
    VendorPurchaseInvoice invoice = invoice(items, pricing);
    invoice.setShippingCharge(BigDecimal.valueOf(chargePaise, 2));
    invoice.setShippingGst(ChargeGst.itemRates());

    PurchaseTaxBasis basis = PurchaseTaxBasisResolver.resolve(
        invoice, pricing::get, PurchaseTaxTreatment.EXCLUSIVE, interstate);

    if (basis.totalTaxable().signum() > 0) {
      BigDecimal shared = basis.charges().stream().map(ChargeLine::taxable)
          .reduce(BigDecimal.ZERO, BigDecimal::add);
      assertEquals(0, shared.compareTo(invoice.getShippingCharge()));
      basis.charges().forEach(c -> assertTrue(c.taxable().signum() >= 0));
    }
  }

  @Property
  void chargeGstNeverMovesTheItems(
      @ForAll("items") List<Item> items,
      @ForAll @IntRange(min = 0, max = 10_000_000) int shippingPaise,
      @ForAll @IntRange(min = 0, max = 10_000_000) int otherPaise,
      @ForAll("choice") ChargeGst shipping,
      @ForAll("choice") ChargeGst other,
      @ForAll boolean interstate) {
    Map<String, PricingView> pricing = new HashMap<>();
    VendorPurchaseInvoice plain = invoice(items, pricing);
    plain.setShippingCharge(BigDecimal.valueOf(shippingPaise, 2));
    plain.setOtherCharges(BigDecimal.valueOf(otherPaise, 2));
    PurchaseTaxBasis before = PurchaseTaxBasisResolver.resolve(
        plain, pricing::get, PurchaseTaxTreatment.EXCLUSIVE, interstate);

    plain.setShippingGst(shipping);
    plain.setOtherChargesGst(other);
    PurchaseTaxBasis after = PurchaseTaxBasisResolver.resolve(
        plain, pricing::get, PurchaseTaxTreatment.EXCLUSIVE, interstate);

    assertEquals(before.lines(), after.lines());
    assertEquals(0, before.chargesTax().signum());
    BigDecimal byKind = after.chargesTax(ChargeKind.SHIPPING)
        .add(after.chargesTax(ChargeKind.OTHER));
    assertEquals(0, byKind.compareTo(after.chargesTax()));
    // At most the highest rate on the charges.
    BigDecimal ceiling = plain.getShippingCharge().add(plain.getOtherCharges())
        .multiply(new BigDecimal("0.40")).add(new BigDecimal("0.10"));
    assertTrue(after.chargesTax().compareTo(ceiling) <= 0);
  }

  @Property
  void theInvoiceTotalIsItemsPlusTaxPlusChargesPlusRoundOff(
      @ForAll("items") List<Item> items,
      @ForAll @IntRange(min = 0, max = 10_000_000) int shippingPaise,
      @ForAll @IntRange(min = 0, max = 10_000_000) int otherPaise,
      @ForAll @IntRange(min = -99, max = 99) int roundOffPaise,
      @ForAll("choice") ChargeGst shipping,
      @ForAll("choice") ChargeGst other) {
    Map<String, PricingView> pricing = new HashMap<>();
    VendorPurchaseInvoice invoice = invoice(items, pricing);
    invoice.setShippingCharge(BigDecimal.valueOf(shippingPaise, 2));
    invoice.setOtherCharges(BigDecimal.valueOf(otherPaise, 2));
    invoice.setRoundOff(BigDecimal.valueOf(roundOffPaise, 2));
    invoice.setShippingGst(shipping);
    invoice.setOtherChargesGst(other);

    PurchaseTaxBasis basis = PurchaseTaxBasisResolver.resolve(
        invoice, pricing::get, PurchaseTaxTreatment.EXCLUSIVE, false);
    PurchaseTaxRecorder.apply(invoice, basis);

    BigDecimal tax = basis.totalTax().add(basis.chargesTax());
    assertEquals(0, invoice.getTaxTotal().compareTo(tax));
    assertEquals(0, invoice.getChargesTax().compareTo(basis.chargesTax()));
    // A charge recorded only (OFF_INVOICE) stays on the bill but is not part of its total.
    BigDecimal expected = basis.totalTaxable().add(tax)
        .add(ChargeGst.onInvoiceAmount(invoice.getShippingCharge(), shipping))
        .add(ChargeGst.onInvoiceAmount(invoice.getOtherCharges(), other))
        .add(invoice.getRoundOff());
    assertEquals(0, invoice.getInvoiceTotal().compareTo(expected));
    if (shipping != null && shipping.getMode() == ChargeGstMode.OFF_INVOICE) {
      assertEquals(0, basis.chargesTax(PurchaseTaxBasis.ChargeKind.SHIPPING).signum(),
          "a charge recorded only carries no GST");
    }
  }
}
