package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.InvoicePreviewRenderer;
import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal2InchInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The cafe order token prints on the thermal and A4 bills unless the shop turned it off. */
class TokenPrintTest {

  private static final InvoicePreviewRenderer A4 =
      new NormalInvoicePreviewRenderer(PrintFixtures.templateEngine());
  private static final List<InvoicePreviewRenderer> ROLLS =
      List.of(
          new Thermal3InchInvoicePreviewRenderer(PrintFixtures.templateEngine()),
          new Thermal2InchInvoicePreviewRenderer(PrintFixtures.templateEngine()));

  private static String print(InvoicePreviewRenderer layout, String tokenNo, Boolean show) {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.setShopName("KITAAB KAFE");
    r.setTokenNo(tokenNo);
    r.setShowTokenNo(show);
    String html = layout.render(r);
    return html.substring(html.indexOf("<body"))
        .replaceAll("<[^>]+>", " ")
        .replaceAll("\\s+", " ")
        .trim();
  }

  @Test
  void aRollStartsWithTheTokenAboveTheShopName() {
    for (InvoicePreviewRenderer roll : ROLLS) {
      assertTrue(print(roll, "12", true).startsWith("12 KITAAB KAFE"), print(roll, "12", true));
      assertTrue(print(roll, "12", null).startsWith("12 KITAAB KAFE"), print(roll, "12", null));
    }
  }

  @Test
  void a4KeepsTheTokenInTheInvoiceDetails() {
    assertTrue(print(A4, "12", true).contains("Token No: 12"));
    assertFalse(print(A4, "12", false).contains("Token No"));
    assertFalse(print(A4, null, true).contains("Token No"));
  }

  @Test
  void aRollStartsWithTheShopNameWhenSwitchedOffOrWithoutAToken() {
    for (InvoicePreviewRenderer roll : ROLLS) {
      assertTrue(print(roll, "12", false).startsWith("KITAAB KAFE"));
      assertTrue(print(roll, null, true).startsWith("KITAAB KAFE"));
      assertTrue(print(roll, "", true).startsWith("KITAAB KAFE"));
    }
  }
}
