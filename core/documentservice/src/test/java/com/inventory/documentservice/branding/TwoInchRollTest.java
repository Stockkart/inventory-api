package com.inventory.documentservice.branding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.preview.Thermal2InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.rest.dto.GenerateKotRequest;
import com.inventory.documentservice.rest.dto.KotItem;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.InvoicePdfService;
import com.inventory.documentservice.service.KotPdfService;
import com.inventory.metrics.MetricsWrapper;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;

/** A 58mm roll prints 48mm wide: every document is one page that size with nothing cut off. */
class TwoInchRollTest {

  private static final float MM_PER_POINT = 25.4f / 72f;
  private static final BigDecimal BIG = new BigDecimal("123456.78");

  private final TemplateEngine engine = PrintFixtures.templateEngine();

  private byte[] bill(GenerateInvoiceRequest request) {
    InvoicePdfService service = new InvoicePdfService();
    ReflectionTestUtils.setField(service, "htmlToPdfConverter", new HtmlToPdfConverter());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    ReflectionTestUtils.setField(
        service, "previewRenderers", List.of(new Thermal2InchInvoicePreviewRenderer(engine)));
    request.setPrinterType("THERMAL_2INCH");
    return service.generateInvoicePdf(request);
  }

  /** Asserts one 48mm page with every letter inside it, and returns its text. */
  private static String textOnTheRoll(byte[] pdf) throws IOException {
    try (PDDocument document = PDDocument.load(pdf)) {
      assertThat(document.getNumberOfPages()).isEqualTo(1);
      float width = document.getPage(0).getMediaBox().getWidth();
      assertThat(width * MM_PER_POINT).isBetween(47.5f, 48.5f);
      List<String> cutOff = new ArrayList<>();
      PDFTextStripper stripper =
          new PDFTextStripper() {
            @Override
            protected void processTextPosition(TextPosition text) {
              if (text.getX() < 0 || text.getX() + text.getWidth() > width) {
                cutOff.add(text.getUnicode());
              }
              super.processTextPosition(text);
            }
          };
      stripper.setSortByPosition(true);
      String printed = stripper.getText(document);
      assertThat(cutOff).isEmpty();
      return printed;
    }
  }

  /** Where the first {@code word} on the page ends, from the left edge. */
  private static float rightEdgeMm(byte[] pdf, String word) throws IOException {
    List<Float> edges = new ArrayList<>();
    try (PDDocument document = PDDocument.load(pdf)) {
      new PDFTextStripper() {
        @Override
        protected void writeString(String text, List<TextPosition> letters) throws IOException {
          int at = text.indexOf(word);
          if (at >= 0) {
            TextPosition last = letters.get(at + word.length() - 1);
            edges.add((last.getX() + last.getWidth()) * MM_PER_POINT);
          }
          super.writeString(text, letters);
        }
      }.getText(document);
    }
    assertThat(edges).as(word).isNotEmpty();
    return edges.get(0);
  }

  @Test
  void aBillKeepsALargeAmountOnOneLine() throws IOException {
    GenerateInvoiceRequest request = PrintFixtures.invoice(3);
    request.getItems().get(0).setPriceToRetail(BIG);
    request.getItems().get(0).setTotalAmount(BIG);
    request.setGrandTotal(BIG);

    String printed = textOnTheRoll(bill(request));

    assertThat(printed).containsPattern("Rs\\. 123456\\.78 +Rs\\. 123456\\.78");
    assertThat(printed).containsPattern("Total Amount +Rs\\. 123456\\.78");
    assertThat(printed).contains("Invoice No: INV-00042").contains("11-12-2026 10:15 AM");
    assertThat(printed).contains("stockkart.co.in");
  }

  @Test
  void thePriceHeadingEndsWhereThePricesEnd() throws IOException {
    GenerateInvoiceRequest invoice = PrintFixtures.invoice(1);
    invoice.getItems().get(0).setPriceToRetail(new BigDecimal("77.77"));
    GenerateCreditNoteRequest note = PrintFixtures.creditNote("CUSTOMER");
    note.setPrinterType("THERMAL_2INCH");
    note.getItems().get(0).setUnitPrice(new BigDecimal("77.77"));

    for (byte[] pdf :
        List.of(
            bill(invoice),
            UnbrandedOutputUnchangedTest.creditNoteService(engine).generateCreditNotePdf(note))) {
      assertThat(rightEdgeMm(pdf, "Price")).isCloseTo(rightEdgeMm(pdf, "77.77"), within(0.5f));
    }
  }

  @Test
  void aWideLogoFitsTheRoll() throws IOException {
    GenerateInvoiceRequest request = PrintFixtures.invoice(1);
    request.setBranding(
        new InvoiceBrandingView(
            BrandedPrintTest.image(900, 100, 255), "CENTER", "LARGE", null, null, null));

    assertThat(new Thermal2InchInvoicePreviewRenderer(engine).render(request)).contains("width:40.0mm");
    textOnTheRoll(bill(request));
  }

  @Test
  void aCreditNoteFitsTheRoll() throws IOException {
    GenerateCreditNoteRequest request = PrintFixtures.creditNote("CUSTOMER");
    request.setPrinterType("THERMAL_2INCH");

    String printed =
        textOnTheRoll(
            UnbrandedOutputUnchangedTest.creditNoteService(engine).generateCreditNotePdf(request));

    assertThat(printed).contains("Credit Note Amt");
  }

  /** The desktop app cuts blank paper off a ticket, so only ink at the end keeps its length. */
  @Test
  void aShortKitchenTicketIsInkedToItsFullLength() throws IOException {
    KotItem item = new KotItem();
    item.setName("Tea");
    item.setQuantity(1);
    GenerateKotRequest request = new GenerateKotRequest();
    request.setKotNo(1);
    request.setRoundNo(1);
    request.setDepartment("KITCHEN");
    request.setItems(List.of(item));
    request.setRoll(PrinterType.THERMAL_2INCH);

    KotPdfService service =
        new KotPdfService(engine, new HtmlToPdfConverter(), mock(MetricsWrapper.class));

    byte[] oneItem = service.generateKotPdf(request);
    textOnTheRoll(oneItem);
    assertThat(lastInkedMm(oneItem)).isBetween(85f, 88f);

    request.setItems(List.of(item, item));
    assertThat(lastInkedMm(service.generateKotPdf(request))).isBetween(57f, 60f);
  }

  /** The printer stops with the last few millimetres inside it; text there is torn off. */
  @Test
  void aBillAndACreditNoteEndWithALineBelowTheText() throws IOException {
    GenerateCreditNoteRequest note = PrintFixtures.creditNote("CUSTOMER");
    note.setPrinterType("THERMAL_2INCH");

    for (byte[] pdf :
        List.of(
            bill(PrintFixtures.invoice(1)),
            UnbrandedOutputUnchangedTest.creditNoteService(engine).generateCreditNotePdf(note))) {
      assertThat(lastInkedMm(pdf) - lastTextMm(pdf)).isBetween(7f, 10f);
    }
  }

  private static float lastTextMm(byte[] pdf) throws IOException {
    float[] last = {0};
    try (PDDocument document = PDDocument.load(pdf)) {
      new PDFTextStripper() {
        @Override
        protected void processTextPosition(TextPosition text) {
          last[0] = Math.max(last[0], text.getYDirAdj() * MM_PER_POINT);
          super.processTextPosition(text);
        }
      }.getText(document);
    }
    return last[0];
  }

  private static float lastInkedMm(byte[] pdf) throws IOException {
    try (PDDocument document = PDDocument.load(pdf)) {
      BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 203.2f);
      for (int y = page.getHeight() - 1; y >= 0; y--) {
        for (int x = 0; x < page.getWidth(); x++) {
          if ((page.getRGB(x, y) & 0xFF) < 170) return y / 8f;
        }
      }
      return 0;
    }
  }

  @Test
  void aKitchenTicketFitsTheRoll() throws IOException {
    KotItem item = new KotItem();
    item.setName("Soft Drink- Coca-Cola Can 180ml");
    item.setQuantity(12);
    item.setExtras(List.of("Extra whipped coffee foam"));
    GenerateKotRequest request = new GenerateKotRequest();
    request.setKotNo(1041);
    request.setRoundNo(2);
    request.setDepartment("KITCHEN");
    request.setTokenNo("112");
    request.setTableLabel("T4");
    request.setOrderType("TAKE_AWAY");
    request.setPrintedAt("01/01 14:05");
    request.setItems(List.of(item));
    request.setRoll(PrinterType.THERMAL_2INCH);

    String printed =
        textOnTheRoll(
            new KotPdfService(engine, new HtmlToPdfConverter(), mock(MetricsWrapper.class))
                .generateKotPdf(request));

    assertThat(printed).contains("TAKE AWAY").contains("01/01 14:05");
  }
}
