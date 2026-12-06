package com.inventory.product.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import com.inventory.product.utils.PurchaseTaxBasis.ChargeKind;
import com.inventory.product.utils.PurchaseTaxBasis.ChargeLine;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** GST on a bill's shipping and other charges. */
class PurchaseTaxBasisResolverChargesTest {

  private final Map<String, PricingView> pricing = new HashMap<>();
  private final List<VendorPurchaseInvoiceLine> lines = new ArrayList<>();
  private final VendorPurchaseInvoice invoice = new VendorPurchaseInvoice();

  private static BigDecimal bd(String value) {
    return new BigDecimal(value);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  private void line(int count, String cost, String halfGst) {
    String id = "inv-" + lines.size();
    VendorPurchaseInvoiceLine line = new VendorPurchaseInvoiceLine();
    line.setLineIndex(lines.size());
    line.setCount(count);
    line.setCostPrice(bd(cost));
    line.setInventoryId(id);
    lines.add(line);
    pricing.put(id, PricingView.builder().costPrice(bd(cost)).cgst(halfGst).sgst(halfGst).build());
  }

  private PurchaseTaxBasis resolve(boolean interstate) {
    return resolve(PurchaseTaxTreatment.EXCLUSIVE, interstate);
  }

  private PurchaseTaxBasis resolve(PurchaseTaxTreatment treatment, boolean interstate) {
    invoice.setLines(lines);
    return PurchaseTaxBasisResolver.resolve(invoice, pricing::get, treatment, interstate);
  }

  @Test
  void noChoiceMeansNoGstOnCharges() {
    line(1, "10000", "9");
    invoice.setShippingCharge(bd("500"));
    invoice.setOtherCharges(bd("100"));

    PurchaseTaxBasis basis = resolve(false);

    assertTrue(basis.charges().isEmpty());
    assertMoney("0", basis.chargesTax());
    assertMoney("1800.00", basis.totalTax());
  }

  @Test
  void shippingAtTheItemsRateIsTheWorkedExample() {
    line(1, "10000", "9");
    invoice.setShippingCharge(bd("500"));
    invoice.setShippingGst(ChargeGst.itemRates());

    PurchaseTaxBasis basis = resolve(false);

    assertEquals(1, basis.charges().size());
    ChargeLine charge = basis.charges().get(0);
    assertEquals(ChargeKind.SHIPPING, charge.kind());
    assertEquals(0, charge.lineIndex());
    assertMoney("500.00", charge.taxable());
    assertMoney("45.00", charge.centralTax());
    assertMoney("45.00", charge.stateTax());
    assertMoney("90.00", basis.chargesTax());
    assertMoney("1800.00", basis.totalTax());
  }

  @Test
  void itemsRatesShareTheChargeByValueAndEachShareTakesItsLineRate() {
    line(1, "6000", "9");   // 18 %
    line(1, "4000", "2.5"); // 5 %
    invoice.setShippingCharge(bd("500"));
    invoice.setShippingGst(ChargeGst.itemRates());

    PurchaseTaxBasis basis = resolve(false);

    assertEquals(2, basis.charges().size());
    assertMoney("300.00", basis.charges().get(0).taxable());
    assertMoney("18", basis.charges().get(0).ratePct());
    assertMoney("200.00", basis.charges().get(1).taxable());
    assertMoney("5", basis.charges().get(1).ratePct());
    // 300 × 18 % + 200 × 5 % = 54 + 10
    assertMoney("64.00", basis.chargesTax());
  }

  @Test
  void theSharesAddUpToTheChargeWithTheRemainderOnTheLastLine() {
    line(1, "100", "9");
    line(1, "100", "9");
    line(1, "100", "9");
    invoice.setShippingCharge(bd("100"));
    invoice.setShippingGst(ChargeGst.itemRates());

    PurchaseTaxBasis basis = resolve(false);

    assertMoney("33.33", basis.charges().get(0).taxable());
    assertMoney("33.33", basis.charges().get(1).taxable());
    assertMoney("33.34", basis.charges().get(2).taxable());
  }

  @Test
  void aFixedRateIsOneLineWithNoItem() {
    line(1, "10000", "2.5");
    invoice.setOtherCharges(bd("200"));
    invoice.setOtherChargesGst(ChargeGst.fixed(18));

    PurchaseTaxBasis basis = resolve(false);

    assertEquals(1, basis.charges().size());
    ChargeLine charge = basis.charges().get(0);
    assertEquals(ChargeKind.OTHER, charge.kind());
    assertNull(charge.lineIndex());
    assertMoney("36.00", charge.tax());
    assertMoney("36.00", basis.chargesTax(ChargeKind.OTHER));
    assertMoney("0", basis.chargesTax(ChargeKind.SHIPPING));
  }

  @Test
  void interstateChargesAreIgst() {
    line(1, "10000", "9");
    invoice.setShippingCharge(bd("500"));
    invoice.setShippingGst(ChargeGst.itemRates());

    ChargeLine charge = resolve(true).charges().get(0);

    assertMoney("90.00", charge.integratedTax());
    assertMoney("0", charge.centralTax());
    assertMoney("0", charge.stateTax());
  }

  @Test
  void theChargeIsBeforeGstAlsoOnAnInclusiveBill() {
    line(1, "1180", "9"); // 1000 taxable + 180 inside
    invoice.setShippingCharge(bd("100"));
    invoice.setShippingGst(ChargeGst.fixed(18));

    PurchaseTaxBasis basis = resolve(PurchaseTaxTreatment.INCLUSIVE, false);

    assertMoney("1000.00", basis.totalTaxable());
    assertMoney("100.00", basis.charges().get(0).taxable());
    assertMoney("18.00", basis.chargesTax());
  }

  @Test
  void zeroRatedItemsGiveNoGstOnAnItemsRateCharge() {
    line(1, "1000", "0");
    invoice.setShippingCharge(bd("100"));
    invoice.setShippingGst(ChargeGst.itemRates());

    assertMoney("0", resolve(false).chargesTax());
  }

  @Test
  void noChargeMeansNoLineWhateverTheChoice() {
    line(1, "1000", "9");
    invoice.setShippingGst(ChargeGst.fixed(18));
    invoice.setOtherChargesGst(ChargeGst.itemRates());

    assertTrue(resolve(false).charges().isEmpty());
  }

  @Test
  void theJournalRatioCountsTheCharges() {
    line(1, "1000", "9");
    invoice.setShippingCharge(bd("100"));
    invoice.setShippingGst(ChargeGst.fixed(5));

    PurchaseTaxBasis.IntraStateSplit split = resolve(false).splitStated(bd("185")).orElseThrow();

    assertMoney("92.50", split.centralTax());
    assertMoney("92.50", split.stateTax());
  }
}
