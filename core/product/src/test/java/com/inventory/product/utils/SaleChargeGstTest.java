package com.inventory.product.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.api.SaleChargeGst;
import com.inventory.product.domain.model.PurchaseItem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** GST on a sale's delivery and other charges: the worked examples from the spec. */
class SaleChargeGstTest {

  private final List<PurchaseItem> items = new ArrayList<>();

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  /** A line priced before tax (not at MRP), so its taxable value is price × quantity. */
  private void line(String hsn, String price, int qty, String halfGst) {
    PurchaseItem item = new PurchaseItem();
    item.setHsn(hsn);
    item.setName("item " + hsn);
    item.setPriceToRetail(bd(price));
    item.setMaximumRetailPrice(bd(price).multiply(bd("2")));
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    items.add(item);
  }

  private SaleChargeGst.Result compute(boolean interstate, String delivery, ChargeGst dGst,
      String other, ChargeGst oGst) {
    return SaleChargeGst.compute(SaleChargeLines.of(items), true, interstate,
        delivery == null ? null : bd(delivery), dGst, other == null ? null : bd(other), oGst);
  }

  @Test
  void deliveryAtTheItemsRatesOnAnEighteenPercentBill() {
    // Spec worked example: ₹1,000 at 18 %, delivery ₹50 → ₹4.50 CGST + ₹4.50 SGST.
    line("1902", "1000", 1, "9");
    SaleChargeGst.Result r = compute(false, "50", ChargeGst.itemRates(), null, null);
    assertEquals(1, r.lines().size());
    SaleChargeGst.Line l = r.lines().get(0);
    assertEquals(SaleChargeGst.Kind.DELIVERY, l.kind());
    assertMoney("50.00", l.taxable());
    assertMoney("18", l.ratePct());
    assertEquals("1902", l.hsnOrSac());
    assertMoney("4.50", r.cgst());
    assertMoney("4.50", r.sgst());
    assertMoney("0", r.igst());
    assertMoney("9.00", r.tax());
  }

  @Test
  void itemsRatesSpreadOverRateGroupsByTaxableValue() {
    // Half the bill at 18 %, half at 0 %: ₹50 delivery is ₹25 at 18 % (₹4.50) and ₹25 at 0 %.
    line("1902", "10", 100, "9");
    line("2501", "20", 50, "0");
    SaleChargeGst.Result r = compute(false, "50", ChargeGst.itemRates(), null, null);
    assertEquals(2, r.lines().size());
    assertMoney("25.00", r.lines().get(0).taxable());
    assertEquals("1902", r.lines().get(0).hsnOrSac());
    assertMoney("25.00", r.lines().get(1).taxable());
    assertEquals("2501", r.lines().get(1).hsnOrSac());
    assertMoney("0", r.lines().get(1).tax());
    assertMoney("4.50", r.tax());
  }

  @Test
  void aFixedRateChargeIsOneLineUnderItsServiceCode() {
    line("1902", "1000", 1, "9");
    SaleChargeGst.Result r = compute(false, null, null, "100", ChargeGst.fixed(18));
    assertEquals(1, r.lines().size());
    assertEquals(SaleChargeGst.Kind.OTHER, r.lines().get(0).kind());
    assertEquals(SaleChargeGst.OTHER_SAC, r.lines().get(0).hsnOrSac());
    assertMoney("9.00", r.cgst());
    assertMoney("9.00", r.sgst());
  }

  @Test
  void deliveryAtAFixedRateUsesTheTransportCode() {
    line("1902", "1000", 1, "9");
    SaleChargeGst.Result r = compute(false, "50", ChargeGst.fixed(5), null, null);
    assertEquals(SaleChargeGst.DELIVERY_SAC, r.lines().get(0).hsnOrSac());
    assertMoney("2.50", r.tax());
  }

  @Test
  void interstateChargesAreIgstOnly() {
    line("1902", "1000", 1, "9");
    SaleChargeGst.Result r = compute(true, "50", ChargeGst.itemRates(), "100", ChargeGst.fixed(18));
    assertMoney("0", r.cgst());
    assertMoney("0", r.sgst());
    assertMoney("27.00", r.igst());
  }

  @Test
  void noGstChoiceOrNoTaxGivesNoLines() {
    line("1902", "1000", 1, "9");
    assertTrue(compute(false, "50", ChargeGst.none(), "100", ChargeGst.none()).isEmpty());
    assertTrue(compute(false, "50", null, null, null).isEmpty());
    assertTrue(SaleChargeGst.compute(SaleChargeLines.of(items), false, false, bd("50"), ChargeGst.itemRates(),
        null, null).isEmpty());
    assertTrue(compute(false, "0", ChargeGst.itemRates(), null, ChargeGst.fixed(18)).isEmpty());
  }

  @Test
  void aChargeRecordedOnlyCarriesNoTax() {
    line("1902", "1000", 1, "9");
    assertTrue(compute(false, "50", ChargeGst.offInvoice(), "100", ChargeGst.offInvoice()).isEmpty());
  }

  @Test
  void itemsRatesWithOnlyTaxFreeGoodsCarriesNoTax() {
    line("2501", "20", 50, "0");
    SaleChargeGst.Result r = compute(false, "50", ChargeGst.itemRates(), null, null);
    assertEquals(1, r.lines().size());
    assertMoney("0", r.tax());
  }
}
