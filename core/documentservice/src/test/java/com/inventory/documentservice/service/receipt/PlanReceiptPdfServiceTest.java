package com.inventory.documentservice.service.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.inventory.documentservice.api.PlanReceiptDocument;
import com.inventory.documentservice.api.PlanReceiptDocument.Line;
import com.inventory.documentservice.api.PlanReceiptDocument.Total;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class PlanReceiptPdfServiceTest {

  private PlanReceiptPdfService service;

  @BeforeEach
  void setUp() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    service = new PlanReceiptPdfService(engine, new HtmlToPdfConverter(), mock(MetricsWrapper.class));
  }

  /** The sample receipt of the approved mockup. */
  private static PlanReceiptDocument.PlanReceiptDocumentBuilder sample() {
    return PlanReceiptDocument.builder()
        .receiptNumber("SKR/2026-27/000123")
        .shopName("Kuber Pharma")
        .gstin("08ABCDE1234F1Z5")
        .phone("9828606899")
        .paidOn("4 Dec 2026, 12:41 AM")
        .method("UPI (Razorpay)")
        .transactionId("pay_U7gV7Kg06sM3k3")
        .lines(List.of(
            new Line("Additional User", "Add-on · valid till 2 Dec 2027", "1", "₹5.00", "−₹2.50", "₹2.50"),
            new Line("Marketing Module", "Add-on · valid till 2 Dec 2027", "1", "₹10.00", "—", "₹10.00")))
        .totals(List.of(
            new Total("Subtotal", "₹15.00", false),
            new Total("Discount", "−₹2.50", false),
            new Total("Wallet credit", "−₹0.25", false),
            new Total("Total paid", "₹12.25", true)))
        .showGstNote(true);
  }

  private static String text(byte[] pdf) throws IOException {
    try (PDDocument doc = PDDocument.load(pdf)) {
      return new PDFTextStripper().getText(doc);
    }
  }

  private static int pages(byte[] pdf) throws IOException {
    try (PDDocument doc = PDDocument.load(pdf)) {
      return doc.getNumberOfPages();
    }
  }

  @Test
  void pdfHasTheReceiptFiguresAndTheRupeeSign() throws IOException {
    byte[] pdf = service.pdf(sample().build());

    assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
    assertThat(pages(pdf)).isEqualTo(1);
    assertThat(text(pdf)).contains("PAYMENT RECEIPT", "SKR/2026-27/000123", "Kuber Pharma", "08ABCDE1234F1Z5",
        "pay_U7gV7Kg06sM3k3", "Additional User", "₹12.25", "It is not a tax invoice.", "Amounts include GST.");
  }

  @Test
  void omitsMissingShopDetails() {
    String html = service.html(sample().gstin(null).phone(null).build());

    assertThat(html).doesNotContain("GSTIN").doesNotContain("Phone").doesNotContain("null");
  }

  @Test
  void escapesShopAndItemText() {
    String html = service.html(sample()
        .shopName("Bad <b>Shop</b> & Sons")
        .lines(List.of(new Line("<script>alert(1)</script> & co", null, "1", "₹5.00", "—", "₹5.00")))
        .build());

    assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; co");
    assertThat(html).contains("Bad &lt;b&gt;Shop&lt;/b&gt; &amp; Sons");
    assertThat(html).doesNotContain("<script>alert").doesNotContain("<b>Shop</b>");
  }

  @Test
  void aWalletReceiptHasNoTransactionIdOrGstNote() {
    String html = service.html(sample().transactionId(null).showGstNote(false).build());

    assertThat(html).doesNotContain("Transaction ID").doesNotContain("Amounts include GST");
    assertThat(html).contains("It is not a tax invoice.");
  }

  @Test
  void aRefundShowsItsLine() throws IOException {
    byte[] pdf = service.pdf(sample().refundedText("Refunded ₹2.50 on 5 Dec 2026").build());

    assertThat(text(pdf)).contains("Refunded ₹2.50 on 5 Dec 2026");
  }

  @Test
  void aLineWithNoSubtitleRenders() throws IOException {
    byte[] pdf = service.pdf(sample()
        .lines(List.of(new Line("Professional", null, "1", "₹12.25", "—", "₹12.25"))).build());

    assertThat(text(pdf)).contains("Professional");
    assertThat(pages(pdf)).isEqualTo(1);
  }

  @Test
  void longTextStaysOnOnePage() throws IOException {
    byte[] pdf = service.pdf(sample()
        .shopName("Kuber Pharma and Sons Wholesale Medicines ".repeat(5))
        .transactionId("pay_" + "A".repeat(120)).build());

    assertThat(pages(pdf)).isEqualTo(1);
  }

  @Test
  void onlyAReceiptThatShowsYearsGetsTheWiderQuantityColumn() throws IOException {
    PlanReceiptDocument years = sample()
        .lines(List.of(new Line("Extra staff", "Add-on", "1 x 2 years", "₹150.00", "—", "₹300.00"))).build();

    assertThat(service.html(years)).contains("width: 16%").doesNotContain("width: 8%");
    assertThat(text(service.pdf(years))).contains("1 x 2 years");
    assertThat(service.html(sample().build())).contains("width: 38%").contains("width: 8%");
  }
}
