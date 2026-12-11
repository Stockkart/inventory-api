package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import com.inventory.documentservice.preview.DotMatrixInvoicePreviewRenderer;
import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.service.CreditNotePdfService;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.InvoiceTextRenderer;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

/**
 * A shop that has uploaded no logo, signature or watermark prints exactly what it printed before
 * those existed. The expected output in {@code src/test/resources/baseline/} was recorded from
 * the templates as they were on main, before any of them was changed.
 *
 * <p>Dot matrix (the text the printer receives and its preview) is compared character for
 * character. The A4 and thermal pages are compared after removing blank space between tags: a
 * part of the template that is switched off still leaves its line break behind, which changes
 * nothing on paper.
 *
 * <p>To record again after an intended layout change: run with {@code -Dbaseline.record=true}.
 */
class UnbrandedOutputUnchangedTest {

  private static final Path RECORD_DIR = Path.of("src/test/resources/baseline");

  private final TemplateEngine engine = PrintFixtures.templateEngine();
  private final InvoiceTextRenderer text = new InvoiceTextRenderer();
  private final CreditNotePdfService creditNotes = creditNoteService(engine);

  static CreditNotePdfService creditNoteService(TemplateEngine engine) {
    CreditNotePdfService service = new CreditNotePdfService();
    ReflectionTestUtils.setField(service, "templateEngine", engine);
    ReflectionTestUtils.setField(service, "htmlToPdfConverter", new HtmlToPdfConverter());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    return service;
  }

  @Test
  void a4Invoice() throws IOException {
    assertSamePage("invoice-a4.html", new NormalInvoicePreviewRenderer(engine).render(PrintFixtures.invoice(3)));
  }

  @Test
  void a4Estimate() throws IOException {
    assertSamePage("estimate-a4.html", new NormalInvoicePreviewRenderer(engine).render(PrintFixtures.estimate(3)));
  }

  @Test
  void thermalInvoice() throws IOException {
    assertSamePage(
        "invoice-thermal.html", new Thermal3InchInvoicePreviewRenderer(engine).render(PrintFixtures.invoice(3)));
  }

  @Test
  void thermalEstimate() throws IOException {
    assertSamePage(
        "estimate-thermal.html", new Thermal3InchInvoicePreviewRenderer(engine).render(PrintFixtures.estimate(3)));
  }

  @Test
  void dotMatrixInvoiceText() throws IOException {
    assertSameCharacters("invoice-dotmatrix.txt", text.render(PrintFixtures.invoice(3)));
  }

  @Test
  void dotMatrixInvoicePreview() throws IOException {
    assertSameCharacters(
        "invoice-dotmatrix-preview.html",
        new DotMatrixInvoicePreviewRenderer(text).render(PrintFixtures.invoice(3)));
  }

  @Test
  void a4CreditNote() throws IOException {
    assertSamePage("credit-note-a4.html", creditNotes.renderCreditNoteHtml(note("CUSTOMER", "NORMAL")));
  }

  @Test
  void a4DebitNote() throws IOException {
    assertSamePage("debit-note-a4.html", creditNotes.renderCreditNoteHtml(note("VENDOR", "NORMAL")));
  }

  @Test
  void thermalCreditNote() throws IOException {
    assertSamePage(
        "credit-note-thermal.html", creditNotes.renderCreditNoteHtml(note("CUSTOMER", "THERMAL_3INCH")));
  }

  @Test
  void dotMatrixCreditNoteText() throws IOException {
    assertSameCharacters("credit-note-dotmatrix.txt", text.render(note("CUSTOMER", "DOT_MATRIX")));
  }

  @Test
  void dotMatrixCreditNotePage() throws IOException {
    assertSameCharacters(
        "credit-note-dotmatrix.html", creditNotes.renderCreditNoteHtml(note("CUSTOMER", "DOT_MATRIX")));
  }

  private static GenerateCreditNoteRequest note(String role, String printer) {
    GenerateCreditNoteRequest request = PrintFixtures.creditNote(role);
    request.setPrinterType(printer);
    return request;
  }

  private static void assertSamePage(String name, String actual) throws IOException {
    if (recording()) {
      record(name, actual);
      return;
    }
    assertEquals(betweenTags(baseline(name)), betweenTags(actual), name);
  }

  private static void assertSameCharacters(String name, String actual) throws IOException {
    if (recording()) {
      record(name, actual);
      return;
    }
    assertEquals(baseline(name), actual, name);
  }

  /** The page without the blank space that sits between one tag and the next. */
  static String betweenTags(String html) {
    return html.replaceAll(">\\s+<", "><").trim();
  }

  private static boolean recording() {
    return Boolean.getBoolean("baseline.record");
  }

  private static void record(String name, String content) throws IOException {
    Files.createDirectories(RECORD_DIR);
    Files.writeString(RECORD_DIR.resolve(name), content, StandardCharsets.UTF_8);
  }

  private static String baseline(String name) throws IOException {
    try (InputStream in = UnbrandedOutputUnchangedTest.class.getResourceAsStream("/baseline/" + name)) {
      assertNotNull(in, "missing baseline " + name);
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
