package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.service.InvoiceTextRenderer;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.thymeleaf.TemplateEngine;

/**
 * Customer Paid and Amount Refund, and each leg of a split bill, on every printed format. All of
 * it is gated by the shop's invoice settings and absent when the cashier entered nothing.
 */
class CashReceivedPrintTest {

  private final TemplateEngine engine = PrintFixtures.templateEngine();
  private final NormalInvoicePreviewRenderer a4 = new NormalInvoicePreviewRenderer(engine);
  private final Thermal3InchInvoicePreviewRenderer thermal = new Thermal3InchInvoicePreviewRenderer(engine);
  private final InvoiceTextRenderer text = new InvoiceTextRenderer();

  private static GenerateInvoiceRequest cashBill() {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setPaymentMethod("CASH");
    r.setCashAmount(new BigDecimal("1350.00"));
    r.setCashReceived(new BigDecimal("1550.00"));
    r.setChangeReturned(new BigDecimal("200.00"));
    return r;
  }

  private void assertAllFormats(GenerateInvoiceRequest r, boolean expectPaid) {
    for (String out : new String[] {a4.render(r), thermal.render(r), text.render(r)}) {
      assertTrue(out.contains("Customer Paid") == expectPaid, out);
      assertTrue(out.contains("Amount Refund") == expectPaid, out);
    }
  }

  @Test
  void customerPaidAndAmountRefundPrintOnEveryFormat() {
    GenerateInvoiceRequest r = cashBill();
    assertAllFormats(r, true);
    assertTrue(a4.render(r).contains("1550.00"));
    assertTrue(a4.render(r).contains("200.00"));
    assertTrue(thermal.render(r).contains("1550.00"));
    assertTrue(text.render(r).contains("1550.00"));
    assertTrue(text.render(r).contains("200.00"));
  }

  @Test
  void nothingPrintsWhenTheCashierEnteredNothing() {
    GenerateInvoiceRequest r = cashBill();
    r.setCashReceived(null);
    r.setChangeReturned(null);
    assertAllFormats(r, false);
  }

  @Test
  void theShopSettingHidesThem() {
    GenerateInvoiceRequest r = cashBill();
    r.setShowCashReceived(false);
    assertAllFormats(r, false);
  }

  @Test
  void aSplitBillPrintsEachLegAmount() {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setPaymentMethod("CASH_ONLINE");
    r.setCashAmount(new BigDecimal("800.00"));
    r.setOnlineAmount(new BigDecimal("550.00"));
    for (String out : new String[] {a4.render(r), thermal.render(r), text.render(r)}) {
      assertTrue(out.contains("800.00"), out);
      assertTrue(out.contains("550.00"), out);
    }
  }

  @Test
  void aSingleLegBillHasNoLegLines() {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setPaymentMethod("CASH");
    r.setCashAmount(new BigDecimal("1350.00"));
    assertTrue(r.getPaymentLegs().isEmpty());
  }

  @Test
  void aTableBillWithPrepaidCashAlsoPrintsTheCashDueNow() {
    // Bill cash leg 460 (200 of it prepaid): 500 handed over, 240 back, so 260 was due now.
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setPaymentMethod("CASH");
    r.setCashAmount(new BigDecimal("460.00"));
    r.setCashReceived(new BigDecimal("500.00"));
    r.setChangeReturned(new BigDecimal("240.00"));
    assertTrue(r.getCashDueNow().compareTo(new BigDecimal("260.00")) == 0);
    for (String out : new String[] {a4.render(r), thermal.render(r), text.render(r)}) {
      assertTrue(out.contains("Cash due now"), out);
      assertTrue(out.contains("260.00"), out);
    }
  }

  @Test
  void cashDueNowIsOmittedWhenItEqualsTheBillsCashLeg() {
    GenerateInvoiceRequest r = cashBill();
    assertNull(r.getCashDueNow());
    assertFalse(a4.render(r).contains("Cash due now"));
  }

  @Test
  void anOldBillWithNoLegsPrintsAsBefore() {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setPaymentMethod("CASH");
    assertTrue(r.getPaymentLegs().isEmpty());
    assertNull(r.getCashDueNow());
    assertAllFormats(r, false);
  }
}
