package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.InvoicePdfService;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

/** A receipt roll has no page: a thermal bill's page is as long as the bill. */
class ThermalPageLengthTest {

  private static final float MM_PER_POINT = 25.4f / 72f;

  private final TemplateEngine engine = PrintFixtures.templateEngine();
  private final InvoicePdfService invoices = invoiceService();

  private InvoicePdfService invoiceService() {
    InvoicePdfService service = new InvoicePdfService();
    ReflectionTestUtils.setField(service, "htmlToPdfConverter", new HtmlToPdfConverter());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    ReflectionTestUtils.setField(
        service,
        "previewRenderers",
        List.of(
            new Thermal3InchInvoicePreviewRenderer(engine),
            new NormalInvoicePreviewRenderer(engine)));
    return service;
  }

  private byte[] thermal(GenerateInvoiceRequest request) {
    request.setPrinterType("THERMAL_3INCH");
    return invoices.generateInvoicePdf(request);
  }

  private byte[] thermalNote() {
    GenerateCreditNoteRequest request = PrintFixtures.creditNote("CUSTOMER");
    request.setPrinterType("THERMAL_3INCH");
    return UnbrandedOutputUnchangedTest.creditNoteService(engine).generateCreditNotePdf(request);
  }

  /** Asserts the PDF is one 72mm wide page and returns its length. */
  private static float onePageHeightMm(byte[] pdf) throws IOException {
    try (PDDocument document = PDDocument.load(pdf)) {
      assertEquals(1, document.getNumberOfPages(), "pages");
      PDRectangle box = document.getPage(0).getMediaBox();
      assertEquals(72f, box.getWidth() * MM_PER_POINT, 0.5f, "width");
      return box.getHeight() * MM_PER_POINT;
    }
  }

  @Test
  void aShortBillDoesNotFeedBlankPaper() throws IOException {
    float mm = onePageHeightMm(thermal(PrintFixtures.invoice(1)));

    assertTrue(mm >= 79.9f && mm < 250f, "one-line bill page was " + mm + "mm");
  }

  @Test
  void aShortEstimateDoesNotFeedBlankPaper() throws IOException {
    float mm = onePageHeightMm(thermal(PrintFixtures.estimate(1)));

    assertTrue(mm >= 79.9f && mm < 250f, "one-line estimate page was " + mm + "mm");
  }

  @Test
  void aShortCreditNoteDoesNotFeedBlankPaper() throws IOException {
    float mm = onePageHeightMm(thermalNote());

    assertTrue(mm >= 79.9f && mm < 300f, "credit note page was " + mm + "mm");
  }

  @Test
  void aBillLongerThan600mmStaysOnOnePage() throws IOException {
    float mm = onePageHeightMm(thermal(PrintFixtures.invoice(120)));

    assertTrue(mm > 600f, "120-line bill page was " + mm + "mm");
  }

  @Test
  void aBillWithALogoIsStillOnePage() throws IOException {
    GenerateInvoiceRequest request = PrintFixtures.invoice(3);
    request.setBranding(
        new InvoiceBrandingView(
            BrandedPrintTest.image(600, 300, 255), "CENTER", "LARGE", null, "MEDIUM", null));

    onePageHeightMm(thermal(request));
  }

  @Test
  void anA4BillKeepsItsOwnPage() throws IOException {
    GenerateInvoiceRequest request = PrintFixtures.invoice(1);
    request.setPrinterType("NORMAL");

    try (PDDocument document = PDDocument.load(invoices.generateInvoicePdf(request))) {
      assertEquals(210f, document.getPage(0).getMediaBox().getWidth() * MM_PER_POINT, 0.5f);
    }
  }
}
