package com.inventory.product.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.api.Test;

/** A cafe menu line carries MRP = price; its own {@code priceIncludesGst} decides the GST. */
class CheckoutUtilsPriceIncludesGstTest {

  private static PurchaseItem menuLine(String price, String rate, Boolean includesGst) {
    PurchaseItem item = new PurchaseItem();
    item.setMaximumRetailPrice(new BigDecimal(price));
    item.setPriceToRetail(new BigDecimal(price));
    item.setQuantity(new BigDecimal("1"));
    BigDecimal half = new BigDecimal(rate).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
    item.setCgst(half.toPlainString());
    item.setSgst(half.toPlainString());
    item.setPriceIncludesGst(includesGst);
    return item;
  }

  @Test
  void aLineWithoutTheFlagKeepsTheMrpRule() {
    assertTrue(CheckoutUtils.isPriceGstInclusive(menuLine("120", "5", null)));
    PurchaseItem belowMrp = menuLine("120", "5", null);
    belowMrp.setPriceToRetail(new BigDecimal("100"));
    assertFalse(CheckoutUtils.isPriceGstInclusive(belowMrp));
  }

  @Test
  void theFlagOverridesTheMrpRuleBothWays() {
    assertTrue(CheckoutUtils.isPriceGstInclusive(menuLine("120", "5", true)));
    assertFalse(CheckoutUtils.isPriceGstInclusive(menuLine("120", "5", false)));
  }

  @Test
  void anInclusiveLineTakesTheGstOutAndAddsNone() {
    PurchaseItem item = menuLine("120", "5", true);
    assertEquals(
        new BigDecimal("114.29"),
        CheckoutUtils.getTaxablePricePerUnit(item).setScale(2, RoundingMode.HALF_UP));
    assertFalse(CheckoutUtils.isTaxApplicableForItem(item, BillingMode.REGULAR));
  }

  @Test
  void anExclusiveLineKeepsThePriceAsTaxableAndAddsGstOnTop() {
    PurchaseItem item = menuLine("120", "5", false);
    assertEquals(
        new BigDecimal("120.00"),
        CheckoutUtils.getTaxablePricePerUnit(item).setScale(2, RoundingMode.HALF_UP));
    assertTrue(CheckoutUtils.isTaxApplicableForItem(item, BillingMode.REGULAR));
  }
}
