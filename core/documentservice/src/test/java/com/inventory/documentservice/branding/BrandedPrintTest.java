package com.inventory.documentservice.branding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.documentservice.preview.DotMatrixInvoicePreviewRenderer;
import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.InvoiceBrandingView.Image;
import com.inventory.documentservice.service.CreditNotePdfService;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.InvoiceTextRenderer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.thymeleaf.TemplateEngine;

/**
 * Where a shop's logo, signature and watermark are printed, by printer: all three on A4 (bills,
 * estimates, credit and debit notes), the logo alone on the 3-inch roll, nothing on dot matrix.
 *
 * <p>The PDFs made here are also written to {@code target/branding-samples/} to be looked at.
 */
class BrandedPrintTest {

  private static final Path SAMPLES = Path.of("target/branding-samples");

  private static final Image LOGO = image(600, 300, 255);
  private static final Image SIGNATURE = image(500, 200, 255);
  private static final Image WATERMARK = image(600, 600, 36);

  private final TemplateEngine engine = PrintFixtures.templateEngine();
  private final NormalInvoicePreviewRenderer a4 = new NormalInvoicePreviewRenderer(engine);
  private final Thermal3InchInvoicePreviewRenderer thermal = new Thermal3InchInvoicePreviewRenderer(engine);
  private final InvoiceTextRenderer text = new InvoiceTextRenderer();
  private final CreditNotePdfService creditNotes = UnbrandedOutputUnchangedTest.creditNoteService(engine);
  private final HtmlToPdfConverter pdf = new HtmlToPdfConverter();

  private static InvoiceBrandingView all(String position, String logoSize, String signatureSize) {
    return new InvoiceBrandingView(LOGO, position, logoSize, SIGNATURE, signatureSize, WATERMARK);
  }

  private static GenerateInvoiceRequest branded(int lines, InvoiceBrandingView view) {
    GenerateInvoiceRequest request = PrintFixtures.invoice(lines);
    request.setBranding(view);
    return request;
  }

  // --- A4 invoice: logo ---

  @ParameterizedTest
  @CsvSource({
    "LEFT, logo-cell logo-left",
    "RIGHT, logo-cell logo-right",
    "CENTER, logo-row",
  })
  void logoIsPlacedWhereTheShopChose(String position, String cssClass) {
    String html = a4.render(branded(3, all(position, "MEDIUM", "MEDIUM")));

    assertThat(html).contains("<div class=\"" + cssClass + "\"><img src=\"" + LOGO.dataUri() + "\"");
    assertEquals(1, count(html, LOGO.dataUri()), "the logo is printed once");
  }

  @Test
  void leftLogoComesBeforeTheShopDetailsAndRightLogoAfter() {
    String left = a4.render(branded(3, all("LEFT", "MEDIUM", "MEDIUM")));
    String right = a4.render(branded(3, all("RIGHT", "MEDIUM", "MEDIUM")));

    assertThat(left.indexOf("logo-cell logo-left")).isLessThan(left.indexOf("<div class=\"seller-info\">"));
    assertThat(right.indexOf("logo-cell logo-right")).isGreaterThan(right.indexOf("<div class=\"seller-info\">"));
  }

  @Test
  void theOtherSideOfTheHeaderIsHeldOpenAsWideAsTheLogo() {
    String left = a4.render(branded(3, all("LEFT", "MEDIUM", "MEDIUM")));
    String right = a4.render(branded(3, all("RIGHT", "LARGE", "MEDIUM")));
    String centre = a4.render(branded(3, all("CENTER", "MEDIUM", "MEDIUM")));

    assertThat(left).contains("<div class=\"logo-cell logo-right\"><div class=\"logo-spacer\" style=\"width:36.0mm\"></div></div>");
    assertThat(right).contains("<div class=\"logo-cell logo-left\"><div class=\"logo-spacer\" style=\"width:52.0mm\"></div></div>");
    assertThat(centre).doesNotContain("<div class=\"logo-spacer\"");
  }

  /**
   * The owner's report: "when we enable the logo, the text shifts right or left; it should always
   * be at the centre". Read from the PDF: where the shop's name is printed.
   */
  @ParameterizedTest
  @CsvSource({"LEFT, SMALL", "LEFT, LARGE", "RIGHT, MEDIUM", "RIGHT, LARGE", "CENTER, LARGE"})
  void theShopNameStaysInTheMiddleOfThePageWhereverTheLogoIs(String position, String size) throws IOException {
    byte[] bytes = pdf.convert(a4.render(branded(3, all(position, size, "MEDIUM"))));

    try (PDDocument document = PDDocument.load(bytes)) {
      double pageCentre = document.getPage(0).getMediaBox().getWidth() / 2;
      assertThat(centreOfLine(document, "CITY CARE PHARMACY"))
          .isCloseTo(pageCentre, org.assertj.core.data.Offset.offset(1.5));
      assertThat(centreOfLine(document, "12 MG Road, Jaipur, Rajasthan, 302001"))
          .isCloseTo(pageCentre, org.assertj.core.data.Offset.offset(1.5));
    }
  }

  @ParameterizedTest
  @CsvSource({"SMALL, 24.0, 12.0", "MEDIUM, 36.0, 18.0", "LARGE, 52.0, 26.0"})
  void logoHeightIs12Or18Or26Millimetres(String size, String widthMm, String heightMm) {
    String html = a4.render(branded(3, all("LEFT", size, "MEDIUM")));

    // 600 x 300 px: twice as wide as it is high
    assertThat(html).contains("style=\"width:" + widthMm + "mm;height:" + heightMm + "mm\"");
  }

  @Test
  void aVeryWideLogoIsHeldTo70MillimetresWithoutBeingSquashed() {
    Image wide = image(600, 60, 255);
    String html = a4.render(branded(3, new InvoiceBrandingView(wide, "LEFT", "LARGE", null, null, null)));

    assertThat(html).contains("style=\"width:70.0mm;height:7.0mm\"");
  }

  @Test
  void logoStillPrintsWhenTheShopHidesItsDetails() {
    GenerateInvoiceRequest request = branded(3, all("LEFT", "MEDIUM", "MEDIUM"));
    request.setShowSellerDetails(false);

    String html = a4.render(request);

    assertThat(html).contains("logo-cell logo-left").doesNotContain("<div class=\"seller-info\">");
  }

  // --- A4 invoice: signature ---

  @ParameterizedTest
  @CsvSource({"SMALL, 25.0, 10.0", "MEDIUM, 37.5, 15.0", "LARGE, 55.0, 22.0"})
  void signatureIsAboveAuthorisedSignatoryAt10Or15Or22Millimetres(
      String size, String widthMm, String heightMm) {
    String html = a4.render(branded(3, all("LEFT", "MEDIUM", size)));

    int cell = html.indexOf("<div class=\"signature-right\">");
    int signature = html.indexOf("<div class=\"signature-image\"><img src=\"" + SIGNATURE.dataUri() + "\"");
    int label = html.indexOf("Authorised Signatory");
    assertThat(cell).isPositive();
    assertThat(signature).isBetween(cell, label);
    assertThat(html).contains("style=\"width:" + widthMm + "mm;height:" + heightMm + "mm\"");
    assertThat(html).contains("class=\"footer-section signed\"");
  }

  @Test
  void signatureIsNotPrintedWhenTheShopHidesTheSignatureLines() {
    GenerateInvoiceRequest request = branded(3, all("LEFT", "MEDIUM", "MEDIUM"));
    request.setShowSignatures(false);

    assertThat(a4.render(request)).doesNotContain(SIGNATURE.dataUri());
  }

  // --- A4 invoice: watermark ---

  @Test
  void watermarkIsCentredOnThePageBehindTheBill() {
    String html = a4.render(branded(3, all("LEFT", "MEDIUM", "MEDIUM")));

    assertThat(html)
        .contains(
            "<div class=\"watermark\" style=\"width:66.67%;left:16.67%;top:26.43%\"><img src=\""
                + WATERMARK.dataUri()
                + "\"");
    assertThat(html).contains("position: fixed").contains("z-index: -1");
  }

  @Test
  void aWideWatermarkIsTwoThirdsOfThePageWideAndKeepsItsShape() {
    Image wide = image(600, 300, 36);

    String html = a4.render(branded(3, new InvoiceBrandingView(null, null, null, null, null, wide)));

    // 140 mm wide and 70 mm high, so 113.5 mm (38.22 % of 297) from the top
    assertThat(html).contains("style=\"width:66.67%;left:16.67%;top:38.22%\"");
  }

  @Test
  void theWatermarkSitsInTheMiddleOfThePaper() throws IOException {
    byte[] marked =
        pdf.convert(a4.render(branded(3, new InvoiceBrandingView(null, null, null, null, null, WATERMARK))));

    try (PDDocument document = PDDocument.load(marked)) {
      BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 50);
      int[] box = tintedBox(page);
      // A4 at 50 dpi is 413 x 585 px; the 140 mm square is 276 px, centred
      assertThat((box[0] + box[2]) / 2.0).isCloseTo(page.getWidth() / 2.0, org.assertj.core.data.Offset.offset(4.0));
      assertThat((box[1] + box[3]) / 2.0).isCloseTo(page.getHeight() / 2.0, org.assertj.core.data.Offset.offset(4.0));
      assertThat((double) box[2] - box[0]).isCloseTo(276, org.assertj.core.data.Offset.offset(6.0));
      assertThat((double) box[3] - box[1]).isCloseTo(276, org.assertj.core.data.Offset.offset(6.0));
    }
  }

  @Test
  void watermarkIsOnEveryPageOfALongBill() throws IOException {
    byte[] plain = pdf.convert(a4.render(PrintFixtures.invoice(130)));
    byte[] marked =
        pdf.convert(
            a4.render(branded(130, new InvoiceBrandingView(null, null, null, null, null, WATERMARK))));
    save("invoice-a4-long-watermark.pdf", marked);

    try (PDDocument without = PDDocument.load(plain);
        PDDocument with = PDDocument.load(marked)) {
      assertThat(with.getNumberOfPages()).isGreaterThanOrEqualTo(3);
      assertEquals(without.getNumberOfPages(), with.getNumberOfPages(), "the watermark adds no page");
      for (int page = 0; page < with.getNumberOfPages(); page++) {
        assertEquals(0, images(without.getPage(page)), "page " + (page + 1) + " without watermark");
        assertEquals(1, images(with.getPage(page)), "page " + (page + 1) + " with watermark");
      }
      // behind the bill: the text is as dark as on the unmarked page, the paper around it is not white
      PDFRenderer renderer = new PDFRenderer(with);
      BufferedImage lastPage = renderer.renderImageWithDPI(with.getNumberOfPages() - 1, 50);
      assertThat(tintedPixels(lastPage)).isGreaterThan(500);
    }
  }

  @Test
  void aBrandedA4BillIsStillOnePage() throws IOException {
    byte[] bytes = pdf.convert(a4.render(branded(3, all("LEFT", "LARGE", "LARGE"))));
    save("invoice-a4-left.pdf", bytes);
    save("invoice-a4-center.pdf", pdf.convert(a4.render(branded(3, all("CENTER", "MEDIUM", "MEDIUM")))));
    save("invoice-a4-right.pdf", pdf.convert(a4.render(branded(3, all("RIGHT", "SMALL", "SMALL")))));
    GenerateInvoiceRequest estimate = PrintFixtures.estimate(3);
    estimate.setBranding(all("LEFT", "MEDIUM", "MEDIUM"));
    save("estimate-a4.pdf", pdf.convert(a4.render(estimate)));

    try (PDDocument document = PDDocument.load(bytes)) {
      assertEquals(1, document.getNumberOfPages());
      assertEquals(3, images(document.getPage(0)), "logo, signature and watermark");
    }
  }

  // --- estimate, credit note, debit note ---

  @Test
  void estimatePrintsAllThree() {
    GenerateInvoiceRequest estimate = PrintFixtures.estimate(3);
    estimate.setBranding(all("CENTER", "MEDIUM", "MEDIUM"));

    String html = a4.render(estimate);

    assertThat(html).contains(LOGO.dataUri()).contains(SIGNATURE.dataUri()).contains(WATERMARK.dataUri());
    // under the "Estimate" title, above the shop name
    assertThat(html.indexOf("<div class=\"logo-row\">"))
        .isBetween(html.indexOf("<div class=\"estimate-header\">"), html.indexOf("<div class=\"seller-info\">"));
  }

  @ParameterizedTest
  @CsvSource({"CUSTOMER", "VENDOR"})
  void creditAndDebitNotesPrintAllThreeOnA4(String role) throws IOException {
    GenerateCreditNoteRequest note = note(role, "NORMAL", all("RIGHT", "MEDIUM", "MEDIUM"));

    String html = creditNotes.renderCreditNoteHtml(note);
    save("note-a4-" + role.toLowerCase() + ".pdf", pdf.convert(html));

    assertThat(html).contains("logo-cell logo-right").contains(WATERMARK.dataUri());
    // on a note the shop signs on the left
    int cell = html.indexOf("<div class=\"signature-left\">");
    int signature = html.indexOf("<div class=\"signature-image\"><img src=\"" + SIGNATURE.dataUri() + "\"");
    assertThat(signature).isBetween(cell, html.indexOf("Authorised Signatory"));
  }

  // --- 3-inch thermal: logo only ---

  @Test
  void thermalBillPrintsTheLogoOnlyAtTheTop() throws IOException {
    String html = thermal.render(branded(3, all("RIGHT", "MEDIUM", "LARGE")));
    save("invoice-thermal.pdf", pdf.convert(html));

    assertThat(html).contains("<div class=\"logo\"><img src=\"" + LOGO.dataUri() + "\" style=\"width:24.0mm;height:12.0mm\"");
    assertThat(html.indexOf("class=\"logo\"")).isLessThan(html.indexOf("class=\"shop-name\""));
    assertThat(html).doesNotContain(SIGNATURE.dataUri()).doesNotContain(WATERMARK.dataUri());
  }

  @Test
  void thermalNotePrintsTheLogoOnly() {
    String html = creditNotes.renderCreditNoteHtml(note("CUSTOMER", "THERMAL_3INCH", all("LEFT", "LARGE", "LARGE")));

    assertThat(html).contains("<div class=\"logo\"><img src=\"" + LOGO.dataUri() + "\" style=\"width:32.0mm;height:16.0mm\"");
    assertThat(html).doesNotContain(SIGNATURE.dataUri()).doesNotContain(WATERMARK.dataUri());
  }

  // --- dot matrix: nothing, to the character ---

  @Test
  void dotMatrixOutputIsTheSameWithAndWithoutImages() {
    InvoiceBrandingView view = all("LEFT", "LARGE", "LARGE");

    assertEquals(text.render(PrintFixtures.invoice(3)), text.render(branded(3, view)));
    assertEquals(
        new DotMatrixInvoicePreviewRenderer(text).render(PrintFixtures.invoice(3)),
        new DotMatrixInvoicePreviewRenderer(text).render(branded(3, view)));
    assertEquals(
        text.render(note("CUSTOMER", "DOT_MATRIX", null)), text.render(note("CUSTOMER", "DOT_MATRIX", view)));
    assertEquals(
        creditNotes.renderCreditNoteHtml(note("VENDOR", "DOT_MATRIX", null)),
        creditNotes.renderCreditNoteHtml(note("VENDOR", "DOT_MATRIX", view)));
  }

  // --- only the server supplies images ---

  @Test
  void imagesCannotBeSentInTheDocumentRequestBody() throws IOException {
    ObjectMapper json = new ObjectMapper();
    String body =
        "{\"invoiceNo\":\"X1\",\"branding\":{\"logo\":{\"dataUri\":\"data:image/png;base64,AAAA\","
            + "\"widthPx\":10,\"heightPx\":10},\"logoPosition\":\"LEFT\"}}";

    GenerateInvoiceRequest invoice = json.readValue(body, GenerateInvoiceRequest.class);
    GenerateCreditNoteRequest note =
        json.readValue(body.replace("invoiceNo", "creditNoteNo"), GenerateCreditNoteRequest.class);

    assertThat(invoice.getInvoiceNo()).isEqualTo("X1");
    assertThat(invoice.getBranding()).isNull();
    assertThat(note.getBranding()).isNull();
    assertThat(json.writeValueAsString(branded(1, all("LEFT", "MEDIUM", "MEDIUM")))).doesNotContain("branding");
  }

  @Test
  void anythingThatIsNotAPngOrJpegDataUriIsLeftOut() {
    Image script = new Image("javascript:alert(1)", 10, 10);
    Image svg = new Image("data:image/svg+xml;base64,PHN2Zy8+", 10, 10);
    Image remote = new Image("https://example.com/logo.png", 10, 10);

    String html = a4.render(branded(3, new InvoiceBrandingView(script, "LEFT", "MEDIUM", svg, "MEDIUM", remote)));

    assertThat(html).doesNotContain("<img").doesNotContain("javascript:").doesNotContain("example.com/logo");
    assertEquals(
        UnbrandedOutputUnchangedTest.betweenTags(a4.render(PrintFixtures.invoice(3))),
        UnbrandedOutputUnchangedTest.betweenTags(html));
  }

  // --- helpers ---

  private static GenerateCreditNoteRequest note(String role, String printer, InvoiceBrandingView view) {
    GenerateCreditNoteRequest request = PrintFixtures.creditNote(role);
    request.setPrinterType(printer);
    request.setBranding(view);
    return request;
  }

  /** A picture with a border, a diagonal and a filled circle; {@code alpha} 255 is solid. */
  private static Image image(int width, int height, int alpha) {
    BufferedImage picture = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = picture.createGraphics();
    g.setColor(new Color(20, 90, 160, alpha));
    g.setStroke(new BasicStroke(Math.max(4, height / 25f)));
    g.drawRect(4, 4, width - 8, height - 8);
    g.drawLine(0, height, width, 0);
    g.fillOval(width / 2 - height / 4, height / 4, height / 2, height / 2);
    g.dispose();
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      ImageIO.write(picture, "png", out);
      return new Image(
          "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray()), width, height);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The horizontal middle, in points, of the first printed line that is exactly {@code text}. */
  private static double centreOfLine(PDDocument document, String text) throws IOException {
    double[] span = {Double.NaN, Double.NaN};
    PDFTextStripper stripper =
        new PDFTextStripper() {
          @Override
          protected void writeString(String line, java.util.List<TextPosition> positions) throws IOException {
            if (Double.isNaN(span[0]) && line.trim().equals(text) && !positions.isEmpty()) {
              TextPosition first = positions.get(0);
              TextPosition last = positions.get(positions.size() - 1);
              span[0] = first.getXDirAdj();
              span[1] = last.getXDirAdj() + last.getWidthDirAdj();
            }
            super.writeString(line, positions);
          }
        };
    stripper.setSortByPosition(true);
    stripper.setEndPage(1);
    stripper.getText(document);
    assertThat(span[0]).as("line \"" + text + "\" is on the page").isNotNaN();
    return (span[0] + span[1]) / 2;
  }

  private static int count(String text, String part) {
    int count = 0;
    for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
      count++;
    }
    return count;
  }

  /** How many pictures the page draws. */
  private static int images(PDPage page) {
    PDResources resources = page.getResources();
    int images = 0;
    for (COSName name : resources.getXObjectNames()) {
      if (resources.isImageXObject(name)) {
        images++;
      }
    }
    return images;
  }

  /** Neither paper white nor ink dark: the faint blue of the test watermark. */
  private static boolean tinted(int rgb) {
    int red = (rgb >> 16) & 0xFF;
    int blue = rgb & 0xFF;
    return blue > 235 && red > 200 && red < 250 && blue - red > 4;
  }

  private static int tintedPixels(BufferedImage page) {
    int tinted = 0;
    for (int y = 0; y < page.getHeight(); y++) {
      for (int x = 0; x < page.getWidth(); x++) {
        if (tinted(page.getRGB(x, y))) {
          tinted++;
        }
      }
    }
    return tinted;
  }

  /** Left, top, right and bottom of the tinted pixels. */
  private static int[] tintedBox(BufferedImage page) {
    int[] box = {page.getWidth(), page.getHeight(), 0, 0};
    for (int y = 0; y < page.getHeight(); y++) {
      for (int x = 0; x < page.getWidth(); x++) {
        if (tinted(page.getRGB(x, y))) {
          box[0] = Math.min(box[0], x);
          box[1] = Math.min(box[1], y);
          box[2] = Math.max(box[2], x);
          box[3] = Math.max(box[3], y);
        }
      }
    }
    return box;
  }

  private static void save(String name, byte[] bytes) throws IOException {
    Files.createDirectories(SAMPLES);
    Files.write(SAMPLES.resolve(name), bytes);
  }
}
