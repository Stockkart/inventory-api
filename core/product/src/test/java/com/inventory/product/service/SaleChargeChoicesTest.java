package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.Shop;
import org.junit.jupiter.api.Test;

/** Bill's own choice, else the shop's remembered one, else the items' rates; no GSTIN = no tax. */
class SaleChargeChoicesTest {

  private final Purchase bill = new Purchase();
  private final Shop shop = new Shop();

  @Test
  void defaultIsTheItemsRatesForAShopWithAGstin() {
    shop.setGstinNo("29ABCDE1234F1ZW");
    SaleChargeChoices.Resolved r = SaleChargeChoices.resolve(bill, shop, true);
    assertEquals(ChargeGst.itemRates(), r.delivery());
    assertEquals(SaleChargeChoices.Source.DEFAULT, r.deliverySource());
    assertEquals(ChargeGst.itemRates(), r.other());
    assertTrue(r.taxApplicable());
  }

  @Test
  void theShopsMemoryBeatsTheDefaultAndTheBillBeatsTheShop() {
    shop.setGstinNo("29ABCDE1234F1ZW");
    shop.setDefaultSaleDeliveryChargeGst(ChargeGst.none());
    shop.setDefaultSaleOtherChargesGst(ChargeGst.fixed(18));
    bill.setOtherChargesGst(ChargeGst.fixed(5));
    SaleChargeChoices.Resolved r = SaleChargeChoices.resolve(bill, shop, true);
    assertEquals(ChargeGst.none(), r.delivery());
    assertEquals(SaleChargeChoices.Source.SHOP, r.deliverySource());
    assertEquals(ChargeGst.fixed(5), r.other());
    assertEquals(SaleChargeChoices.Source.STATED, r.otherSource());
  }

  @Test
  void noGstinOrTaxFreeBillingMeansNoTax() {
    assertFalse(SaleChargeChoices.resolve(bill, shop, true).taxApplicable());
    shop.setGstinNo("29ABCDE1234F1ZW");
    assertFalse(SaleChargeChoices.resolve(bill, shop, false).taxApplicable());
    assertFalse(SaleChargeChoices.resolve(bill, null, true).taxApplicable());
  }
}
