package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.service.CreditNotePdfService;
import com.inventory.documentservice.service.InvoiceTextRenderer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.thymeleaf.TemplateEngine;

/**
 * Extras print indented under the dish on every printer the bill and the credit note go to, with
 * the line's one amount unchanged. A line with no extras prints exactly as before: that part is
 * {@link UnbrandedOutputUnchangedTest}'s baselines.
 */
class ExtrasPrintTest {

  private static final List<String> EXTRAS = List.of("Thin crust", "Paneer");
  private static final String DISH = "Paracetamol 500 mg strip 1";

  private final TemplateEngine engine = PrintFixtures.templateEngine();
  private final InvoiceTextRenderer text = new InvoiceTextRenderer();
  private final CreditNotePdfService creditNotes =
      UnbrandedOutputUnchangedTest.creditNoteService(engine);

  private static GenerateInvoiceRequest invoice() {
    GenerateInvoiceRequest r = PrintFixtures.invoice(2);
    r.getItems().get(0).setExtras(EXTRAS);
    return r;
  }

  private static GenerateCreditNoteRequest note(String printer) {
    GenerateCreditNoteRequest r = PrintFixtures.creditNote("CUSTOMER");
    r.setPrinterType(printer);
    r.getItems().get(0).setExtras(EXTRAS);
    return r;
  }

  /** Dish first, then each extra in order, each once; the second dish has none. */
  private static void assertShownUnderTheDish(String page) {
    int dish = page.indexOf(DISH);
    int thin = page.indexOf("Thin crust", dish);
    int paneer = page.indexOf("Paneer", thin);
    assertTrue(dish >= 0 && thin > dish && paneer > thin, "dish, then Thin crust, then Paneer");
    assertEquals(1, count(page, "Thin crust"), "an extra prints once");
    assertEquals(1, count(page, "Paneer"), "an extra prints once");
  }

  private static int count(String page, String needle) {
    int n = 0;
    for (int i = page.indexOf(needle); i >= 0; i = page.indexOf(needle, i + 1)) {
      n++;
    }
    return n;
  }

  @Test
  void a4Invoice() {
    assertShownUnderTheDish(new NormalInvoicePreviewRenderer(engine).render(invoice()));
  }

  @Test
  void thermalInvoice() {
    assertShownUnderTheDish(new Thermal3InchInvoicePreviewRenderer(engine).render(invoice()));
  }

  @Test
  void a4CreditNote() {
    assertShownUnderTheDish(creditNotes.renderCreditNoteHtml(note("NORMAL")));
  }

  @Test
  void thermalCreditNote() {
    assertShownUnderTheDish(creditNotes.renderCreditNoteHtml(note("THERMAL_3INCH")));
  }

  @Test
  void dotMatrixCreditNoteTemplate() {
    assertShownUnderTheDish(creditNotes.renderCreditNoteHtml(note("DOT_MATRIX")));
  }

  @Test
  void invoiceTextRendererShowsExtrasIndentedUnderTheDish() {
    String page = text.render(invoice());
    assertShownUnderTheDish(page);
    assertTrue(page.contains("+ Thin crust"), "indented, one per line");
  }

  @Test
  void creditNoteTextShowsExtrasIndentedUnderTheDish() {
    String page = text.render(note("DOT_MATRIX"));
    assertShownUnderTheDish(page);
    assertTrue(page.contains("+ Thin crust"), "indented, one per line");
  }

  @Test
  void estimateTextShowsExtrasToo() {
    GenerateInvoiceRequest estimate = PrintFixtures.estimate(2);
    estimate.getItems().get(0).setExtras(EXTRAS);
    assertShownUnderTheDish(text.render(estimate));
  }
}
