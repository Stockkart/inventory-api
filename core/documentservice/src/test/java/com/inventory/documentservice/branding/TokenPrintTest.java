package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import org.junit.jupiter.api.Test;

/** The cafe order token prints on the 3-inch bill unless the shop turned it off. */
class TokenPrintTest {

  private final Thermal3InchInvoicePreviewRenderer thermal =
      new Thermal3InchInvoicePreviewRenderer(PrintFixtures.templateEngine());

  private String print(String tokenNo, Boolean show) {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setTokenNo(tokenNo);
    r.setShowTokenNo(show);
    return thermal.render(r).replaceAll("<[^>]+>", "").replaceAll("\\s+", " ");
  }

  @Test
  void theTokenPrintsWhenTheSwitchIsOnOrNeverSet() {
    assertTrue(print("12", true).contains("Token No: 12"));
    assertTrue(print("12", null).contains("Token No: 12"));
  }

  @Test
  void nothingPrintsWhenSwitchedOffOrWithoutAToken() {
    assertFalse(print("12", false).contains("Token No"));
    assertFalse(print(null, true).contains("Token No"));
    assertFalse(print("", true).contains("Token No"));
  }
}
