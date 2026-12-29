package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BillingMode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** The settings preview has something to show for the Customer Paid and token switches. */
class InvoiceSettingsSampleCashTest {

  private final InvoiceSettingsService service = new InvoiceSettingsService();

  @Test
  void theSampleSaleShowsWhatWasPaidAndTheRefund() {
    GenerateInvoiceRequest sample = service.buildSampleInvoice(new Shop(), BillingMode.REGULAR);

    assertEquals(0, new BigDecimal("500.00").compareTo(sample.getCashReceived()));
    assertEquals(
        0,
        new BigDecimal("500.00")
            .subtract(sample.getGrandTotal())
            .compareTo(sample.getChangeReturned()));
    assertEquals(0, sample.getGrandTotal().compareTo(sample.getCashAmount()));
  }

  @Test
  void onlyACafeSampleHasAToken() {
    Shop cafe = new Shop();
    cafe.setVerticalId("cafe");

    assertEquals("12", service.buildSampleInvoice(cafe, BillingMode.REGULAR).getTokenNo());
    assertNull(service.buildSampleInvoice(new Shop(), BillingMode.REGULAR).getTokenNo());
  }

  @Test
  void anEstimateSampleHasNone() {
    GenerateInvoiceRequest sample = service.buildSampleInvoice(new Shop(), BillingMode.BASIC);

    assertNull(sample.getCashReceived());
    assertNull(sample.getChangeReturned());
  }
}
