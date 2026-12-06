package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ChargeGstMode;
import com.inventory.product.domain.model.VendorPurchaseInvoice.AmendedHeaderSnapshot;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class VendorPurchaseInvoiceChangedFieldsTest {

  private static AmendedHeaderSnapshot header(ChargeGst shipping, String chargesTax) {
    AmendedHeaderSnapshot s = new AmendedHeaderSnapshot();
    s.setShippingGst(shipping);
    s.setChargesTax(chargesTax == null ? null : new BigDecimal(chargesTax));
    return s;
  }

  @Test
  void anOldBillWithoutAChoiceIsTheSameAsNoGst() {
    assertEquals(List.of(), VendorPurchaseInvoiceService.changedFields(
        header(null, null), header(ChargeGst.none(), "0")));
  }

  @Test
  void aNewChoiceAndTheGstItAddsAreListed() {
    assertEquals(List.of("shippingGst", "chargesTax"), VendorPurchaseInvoiceService.changedFields(
        header(null, null), header(ChargeGst.itemRates(), "90")));
  }

  @Test
  void fixedRatesCompareByValue() {
    assertEquals(List.of(), VendorPurchaseInvoiceService.changedFields(
        header(ChargeGst.fixed(18), "18"),
        header(new ChargeGst(ChargeGstMode.FIXED, new BigDecimal("18.00")), "18.00")));
    assertEquals(List.of("shippingGst"), VendorPurchaseInvoiceService.changedFields(
        header(ChargeGst.fixed(18), "18"), header(ChargeGst.fixed(5), "18")));
  }
}
