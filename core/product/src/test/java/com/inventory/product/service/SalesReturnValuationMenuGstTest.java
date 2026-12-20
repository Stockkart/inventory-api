package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** A menu line is returned the way it was sold: GST inside the price, or added on top of it. */
class SalesReturnValuationMenuGstTest {

  private static PurchaseItem menuLine(boolean includesGst) {
    PurchaseItem item = new PurchaseItem();
    item.setSellMode("menu");
    item.setPriceToRetail(new BigDecimal("120"));
    item.setMaximumRetailPrice(new BigDecimal("120"));
    item.setQuantity(BigDecimal.ONE);
    item.setBaseQuantity(1);
    item.setCgst("2.5");
    item.setSgst("2.5");
    item.setPriceIncludesGst(includesGst);
    return item;
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "was " + actual);
  }

  @Test
  void inclusiveMenuLineReturnsWhatTheCustomerPaidAndReversesTheGstInside() {
    SalesReturnValuation.LineAmounts line =
        SalesReturnValuation.lineAmounts(menuLine(true), 1, 1, BillingMode.REGULAR, false, true);
    // The refund is exactly what was paid; taxable is what is left after the two GST heads.
    assertMoney("114.28", line.taxable());
    assertMoney("2.86", line.cgst());
    assertMoney("2.86", line.sgst());
    assertMoney("120.00", line.lineTotal());
  }

  @Test
  void exclusiveMenuLineReturnsThePriceAndTheGstAddedOnTop() {
    SalesReturnValuation.LineAmounts line =
        SalesReturnValuation.lineAmounts(menuLine(false), 1, 1, BillingMode.REGULAR, false, true);
    assertMoney("120.00", line.taxable());
    assertMoney("3.00", line.cgst());
    assertMoney("3.00", line.sgst());
    assertMoney("126.00", line.lineTotal());
  }
}
