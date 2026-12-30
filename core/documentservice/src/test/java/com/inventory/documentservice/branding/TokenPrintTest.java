package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.InvoicePreviewRenderer;
import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The cafe order token prints on the 3-inch and A4 bills unless the shop turned it off. */
class TokenPrintTest {

  private final List<InvoicePreviewRenderer> layouts =
      List.of(
          new Thermal3InchInvoicePreviewRenderer(PrintFixtures.templateEngine()),
          new NormalInvoicePreviewRenderer(PrintFixtures.templateEngine()));

  private List<String> print(String tokenNo, Boolean show) {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setTokenNo(tokenNo);
    r.setShowTokenNo(show);
    return layouts.stream()
        .map(l -> l.render(r).replaceAll("<[^>]+>", "").replaceAll("\\s+", " "))
        .toList();
  }

  @Test
  void theTokenPrintsWhenTheSwitchIsOnOrNeverSet() {
    print("12", true).forEach(bill -> assertTrue(bill.contains("Token No: 12"), bill));
    print("12", null).forEach(bill -> assertTrue(bill.contains("Token No: 12"), bill));
  }

  @Test
  void nothingPrintsWhenSwitchedOffOrWithoutAToken() {
    print("12", false).forEach(bill -> assertFalse(bill.contains("Token No"), bill));
    print(null, true).forEach(bill -> assertFalse(bill.contains("Token No"), bill));
    print("", true).forEach(bill -> assertFalse(bill.contains("Token No"), bill));
  }
}
