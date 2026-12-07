package com.inventory.documentservice.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The dot-matrix bill prints the shop's charges as their own rows, and nothing when there are none. */
class InvoiceTextRendererChargesTest {

  private final InvoiceTextRenderer renderer = new InvoiceTextRenderer();

  private static GenerateInvoiceRequest bill() {
    GenerateInvoiceRequest request = new GenerateInvoiceRequest();
    request.setDocumentType("SALE");
    request.setBillingMode("REGULAR");
    request.setItems(List.of());
    request.setSubTotal(new BigDecimal("1000.00"));
    request.setGrandTotal(new BigDecimal("1239.00"));
    request.setSgstPercent(new BigDecimal("9"));
    request.setCgstPercent(new BigDecimal("9"));
    request.setSgstAmount(new BigDecimal("94.50"));
    request.setCgstAmount(new BigDecimal("94.50"));
    return request;
  }

  @Test
  void chargesPrintBetweenTheDiscountAndTheTax() {
    GenerateInvoiceRequest request = bill();
    request.setDeliveryCharge(new BigDecimal("50.00"));
    request.setOtherCharges(new BigDecimal("100.00"));
    String text = renderer.render(request);
    assertTrue(text.contains("Add Delivery"), text);
    assertTrue(text.contains("50.00"), text);
    assertTrue(text.contains("Add Charges"), text);
    assertTrue(text.indexOf("Add Delivery") < text.indexOf("Add SGST"), "charges before the tax rows");
  }

  @Test
  void noChargesPrintNoRows() {
    String text = renderer.render(bill());
    assertFalse(text.contains("Add Delivery"), text);
    assertFalse(text.contains("Add Charges"), text);
  }
}
