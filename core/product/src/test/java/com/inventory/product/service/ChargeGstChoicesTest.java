package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.rest.dto.request.VendorPurchaseInvoiceRequest;
import com.inventory.user.domain.model.Vendor;
import com.inventory.user.domain.repository.VendorRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** The bill's choice, else the vendor's usual, else none; and remembering it at stock-in. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChargeGstChoicesTest {

  @Mock private VendorRepository vendorRepository;
  @InjectMocks private InventoryService inventoryService;
  private final Vendor vendor = new Vendor();
  private ChargeGstChoices choices;

  @BeforeEach
  void setUp() {
    when(vendorRepository.findById("v1")).thenReturn(Optional.of(vendor));
    choices = new ChargeGstChoices(new PurchaseTaxTreatmentResolver(vendorRepository));
  }

  private static VendorPurchaseInvoiceRequest bill(String shipping, ChargeGst shippingGst,
      String other, ChargeGst otherGst) {
    VendorPurchaseInvoiceRequest r = new VendorPurchaseInvoiceRequest();
    r.setShippingCharge(shipping == null ? null : new BigDecimal(shipping));
    r.setShippingGst(shippingGst);
    r.setOtherCharges(other == null ? null : new BigDecimal(other));
    r.setOtherChargesGst(otherGst);
    return r;
  }

  @Test
  void theBillWinsThenTheVendorThenNone() {
    vendor.setDefaultShippingGst(ChargeGst.itemRates());

    ChargeGstChoices.Resolved r = choices.resolve(null, null, "v1");
    assertEquals(ChargeGst.itemRates(), r.shipping());
    assertEquals(ChargeGstChoices.Source.VENDOR, r.shippingSource());
    assertEquals(ChargeGst.none(), r.other());
    assertEquals(ChargeGstChoices.Source.NONE, r.otherSource());

    ChargeGstChoices.Resolved stated = choices.resolve(ChargeGst.fixed(5), null, "v1");
    assertEquals(ChargeGst.fixed(5), stated.shipping());
    assertEquals(ChargeGstChoices.Source.STATED, stated.shippingSource());
    assertEquals(ChargeGst.none(), choices.resolve(null, null, null).shipping());
  }

  @Test
  void stockInKeepsAnExplicitChoiceForACharge() {
    inventoryService.rememberVendorChargeGst("v1", bill("500", ChargeGst.itemRates(), null, null));

    assertEquals(ChargeGst.itemRates(), vendor.getDefaultShippingGst());
    verify(vendorRepository).save(vendor);
  }

  @Test
  void aBillWithoutTheChargeSaysNothingAboutIt() {
    inventoryService.rememberVendorChargeGst("v1",
        bill("0", ChargeGst.itemRates(), null, ChargeGst.fixed(18)));

    verify(vendorRepository, never()).save(any());
  }

  @Test
  void rememberingNeverFails() {
    when(vendorRepository.findById("v1")).thenThrow(new IllegalStateException("db down"));

    inventoryService.rememberVendorChargeGst("v1", bill("1", ChargeGst.itemRates(), null, null));
  }
}
