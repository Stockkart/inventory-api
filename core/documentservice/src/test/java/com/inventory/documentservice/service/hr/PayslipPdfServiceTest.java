package com.inventory.documentservice.service.hr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PayslipLook;
import com.inventory.documentservice.rest.dto.hr.PayslipDocumentRequest;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** The real {@code templates/hr/payslip.html} rendered to HTML and to a PDF (HR R10.2). */
class PayslipPdfServiceTest {

  private static PayslipPdfService service() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding("UTF-8");
    // SpringTemplateEngine (SpEL), as the app's auto-configuration; plain Thymeleaf needs OGNL
    TemplateEngine engine = new org.thymeleaf.spring6.SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    PayslipPdfService service = new PayslipPdfService();
    ReflectionTestUtils.setField(service, "templateEngine", engine);
    ReflectionTestUtils.setField(service, "htmlToPdfConverter", new HtmlToPdfConverter());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    return service;
  }

  private static PayslipDocumentRequest request() {
    return PayslipDocumentRequest.builder()
        .shopName("Sharma Stores")
        .shopAddress("12 MG Road, Pune")
        .employeeName("Asha")
        .employeeCode("EMP-001")
        .designation("Helper")
        .periodLabel("April 2025")
        .dayRows(List.of(new PayslipDocumentRequest.Row("Present", "24"),
            new PayslipDocumentRequest.Row("Paid days", "28 of 30")))
        .earnings(List.of(new PayslipDocumentRequest.Item("Basic pay",
            new BigDecimal("135333.33"))))
        .deductions(List.of(new PayslipDocumentRequest.Item("Advance recovery",
            new BigDecimal("1000"))))
        .grossPay(new BigDecimal("135333.33"))
        .totalDeductions(new BigDecimal("1000"))
        .netBeforeRounding(new BigDecimal("134333.33"))
        .rounding(new BigDecimal("-0.33"))
        .netPay(new BigDecimal("134333"))
        .netPayInWords("One Lakh Thirty Four Thousands Three Hundred and Thirty Three Rupees only")
        .advanceBalance(new BigDecimal("2000"))
        .generatedAtLabel("Generated 03 May 2025, 10:15")
        .build();
  }

  @Test
  void theHtmlShowsShopEmployeeDaysPayAndWords() {
    String html = service().renderHtml(request());

    for (String expected : List.of("Sharma Stores", "12 MG Road, Pune", "Asha", "EMP-001",
        "Helper", "Payslip for April 2025", "28 of 30", "Basic pay", "Rs. 1,35,333.33",
        "Advance recovery", "Rs. 1,34,333.00", "Rs. -0.33", "Advance balance still owed",
        "Rs. 2,000.00", "One Lakh Thirty Four Thousands")) {
      assertTrue(html.contains(expected), "missing " + expected);
    }
  }

  @Test
  void noAddressNoRoundingAndNoAdvanceAreLeftOut() {
    PayslipDocumentRequest r = request();
    r.setShopAddress(null);
    r.setRounding(BigDecimal.ZERO);
    r.setAdvanceBalance(null);

    String html = service().renderHtml(r);

    assertFalse(html.contains("Pay before rounding"));
    assertFalse(html.contains("Advance balance still owed"));
    assertFalse(html.contains("company-details\">"));
  }

  /**
   * Every part filled in, the join date and bank details too: with the default look the page is
   * today's payslip, recorded from the template before the look existed (payslip-template T3.1).
   */
  static PayslipDocumentRequest fullRequest() {
    PayslipDocumentRequest r = request();
    r.setEmployeeIds(List.of(new PayslipDocumentRequest.Row("UAN", "100200300400"),
        new PayslipDocumentRequest.Row("ESI number", "3100123456")));
    r.setEmployerContributions(List.of(new PayslipDocumentRequest.Item("Employer ESI",
        new BigDecimal("1100"))));
    r.setPaymentNote("Paid on 2025-05-02 (Bank)");
    r.setJoinDateLabel("01 Apr 2024");
    r.setPaymentMethodLabel("Bank transfer");
    r.setBankAccountLast4("6789");
    return r;
  }

  @Test
  void theDefaultLookIsTodaysPayslip() throws IOException {
    String html = service().renderHtml(fullRequest());
    PayslipDocumentRequest withDefaultLook = fullRequest();
    withDefaultLook.setLook(PayslipLook.DEFAULT);

    assertSamePage("payslip-default.html", html);
    assertSamePage("payslip-default.html", service().renderHtml(withDefaultLook));
    assertFalse(html.contains("6789"));
    assertFalse(html.contains("01 Apr 2024"));
  }

  @Test
  void theDefaultLookIsTodaysPayslipWithPartsMissing() throws IOException {
    PayslipDocumentRequest r = request();
    r.setShopAddress(null);
    r.setDesignation(null);
    r.setDeductions(List.of());
    r.setRounding(BigDecimal.ZERO);
    r.setAdvanceBalance(null);

    assertSamePage("payslip-default-minimal.html", service().renderHtml(r));
  }

  private static void assertSamePage(String name, String actual) throws IOException {
    if (Boolean.getBoolean("baseline.record")) {
      Files.createDirectories(Path.of("src/test/resources/baseline"));
      Files.writeString(Path.of("src/test/resources/baseline", name), actual,
          StandardCharsets.UTF_8);
      return;
    }
    try (InputStream in = PayslipPdfServiceTest.class.getResourceAsStream("/baseline/" + name)) {
      assertNotNull(in, "missing baseline " + name);
      String expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      // a switched-off part leaves its line break behind, which changes nothing on paper
      assertEquals(betweenTags(expected), betweenTags(actual), name);
    }
  }

  /** As {@code UnbrandedOutputUnchangedTest}: the page without the blank space between tags. */
  private static String betweenTags(String html) {
    return html.replaceAll(">\\s+<", "><").trim();
  }

  @Test
  void itRendersAPdf() {
    byte[] pdf = service().generate(request());

    assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
  }

  // ---- the shop's look (payslip-template T3) ----------------------------------------------------

  private static final List<String> COLOURS =
      java.util.Arrays.asList(null, "#1F3A68", "#1E6B3A", "#7A1F2B", "#5B2A86");

  private static final PayslipLook.Sections NONE =
      new PayslipLook.Sections(false, false, false, false, false, false, false, false, false, false);

  private static final PayslipLook.Sections ALL =
      new PayslipLook.Sections(true, true, true, true, true, true, true, true, true, true);

  private static PayslipLook look(String layout, String colour, PayslipLook.Sections sections) {
    return new PayslipLook(layout, colour, sections, "Payslip", null, null, null, null, null, null,
        null);
  }

  private static PayslipLook withPictures(PayslipLook l, InvoiceBrandingView.Image logo,
      String position, InvoiceBrandingView.Image signature) {
    return new PayslipLook(l.layout(), l.accentColor(), l.sections(), l.title(), l.headerNote(),
        l.footerNote(), logo, position, "MEDIUM", signature, "MEDIUM");
  }

  private static String render(PayslipLook look) {
    PayslipDocumentRequest r = fullRequest();
    r.setLook(look);
    return service().renderHtml(r);
  }

  /** A real PNG of that size, as the bill's picture store hands it over. */
  static InvoiceBrandingView.Image png(int width, int height) throws IOException {
    java.awt.image.BufferedImage image =
        new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(image, "png", out);
    return new InvoiceBrandingView.Image("data:image/png;base64,"
        + java.util.Base64.getEncoder().encodeToString(out.toByteArray()), width, height);
  }

  @Test
  void everyLayoutAndColourRendersAPdf() {
    for (String layout : List.of("STANDARD", "COMPACT")) {
      for (String colour : COLOURS) {
        PayslipDocumentRequest r = fullRequest();
        r.setLook(look(layout, colour, ALL));

        byte[] pdf = service().generate(r);

        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII), layout + colour);
      }
    }
  }

  @Test
  void theColourIsUsedForTheBandHeadingsAndNetPay() {
    String html = render(look("STANDARD", "#1f3a68", PayslipLook.Sections.DEFAULT));

    assertTrue(html.contains("background: #1F3A68"));
    assertTrue(html.contains("background: #E4E7ED"), "light heading colour");
    assertFalse(render(look("STANDARD", "red;} body{display:none", PayslipLook.Sections.DEFAULT))
        .contains("display:none"), "only a #RRGGBB colour reaches the page");
  }

  @Test
  void compactIsOneColumnWithTheDaysOnOneLine() {
    String html = render(look("COMPACT", null, PayslipLook.Sections.DEFAULT));

    assertFalse(html.contains("class=\"pay-columns\""));
    assertFalse(html.contains("class=\"days-table\""));
    assertTrue(html.contains("Present 24 | Paid days 28 of 30"));
    assertTrue(html.contains("<body class=\"compact\">"));
    assertTrue(html.indexOf("Gross pay") < html.indexOf("Total deductions"));
  }

  @Test
  void hiddenSectionsAreLeftOut() {
    for (String layout : List.of("STANDARD", "COMPACT")) {
      String html = render(look(layout, null, NONE));

      for (String gone : List.of("12 MG Road, Pune", "Helper", "100200300400", "3100123456",
          "Present", "Paid days", "Employer ESI", "Advance balance still owed",
          "Net pay in words", "Paid on 2025-05-02", "Join date", "Paid by")) {
        assertFalse(html.contains(gone), layout + " still shows " + gone);
      }
      for (String kept : List.of("Sharma Stores", "Asha", "EMP-001", "Pay period", "Basic pay",
          "Advance recovery", "Rs. 1,34,333.00", "Generated 03 May 2025, 10:15")) {
        assertTrue(html.contains(kept), layout + " lost " + kept);
      }
    }
  }

  @Test
  void joinDateAndOnlyTheLastFourDigitsOfTheAccountArePrinted() {
    PayslipDocumentRequest r = fullRequest();
    r.setLook(look("STANDARD", null, ALL));
    // even if a caller sent the whole number, only its last 4 digits reach the page
    r.setBankAccountLast4("1234 5678 9012");

    String html = service().renderHtml(r);

    assertTrue(html.contains("01 Apr 2024"));
    assertTrue(html.contains("Bank transfer, account ending 9012"));
    assertFalse(html.contains("5678"));
    assertEquals("9012", PayslipPdfService.last4("123456789012"));
    assertEquals(null, PayslipPdfService.last4(" - "));
  }

  @Test
  void cashWithoutAnAccountPrintsTheMethodOnly() {
    PayslipDocumentRequest r = fullRequest();
    r.setLook(look("STANDARD", null, ALL));
    r.setPaymentMethodLabel("Cash");
    r.setBankAccountLast4(null);

    assertTrue(service().renderHtml(r).contains(">Cash<"));
  }

  @Test
  void titleAndNotesArePlainText() {
    PayslipDocumentRequest r = fullRequest();
    r.setLook(new PayslipLook("STANDARD", null, PayslipLook.Sections.DEFAULT, "Salary slip",
        "<b>Confidential</b>", "Questions? Call HR on 98765 43210", null, null, null, null, null));

    String html = service().renderHtml(r);

    assertTrue(html.contains("Salary slip for April 2025"));
    assertTrue(html.contains("<title>Salary slip</title>"));
    assertTrue(html.contains("&lt;b&gt;Confidential&lt;/b&gt;"));
    assertFalse(html.contains("<b>Confidential"));
    assertTrue(html.contains("Questions? Call HR on 98765 43210"));
  }

  @Test
  void aBlankTitleIsPayslip() {
    PayslipDocumentRequest r = fullRequest();
    r.setLook(new PayslipLook("STANDARD", null, null, "  ", null, null, null, null, null, null,
        null));

    assertTrue(service().renderHtml(r).contains("Payslip for April 2025"));
  }

  @Test
  void logoAndSignatureArePrintedLikeOnTheBill() throws IOException {
    for (String position : List.of("LEFT", "CENTER", "RIGHT")) {
      PayslipDocumentRequest r = fullRequest();
      r.setLook(withPictures(look("STANDARD", "#1F3A68", PayslipLook.Sections.DEFAULT),
          png(300, 150), position, png(250, 100)));

      String html = service().renderHtml(r);
      byte[] pdf = service().generate(r);

      assertTrue(html.contains("data:image/png;base64,"), position);
      assertTrue(html.contains("Authorised Signatory"), position);
      assertFalse(html.contains("needs no signature"), position);
      // beside the name, an empty cell as wide as the logo keeps the name in the middle
      assertEquals(!"CENTER".equals(position), html.contains("logo-spacer\" style=\"width:36.0mm"),
          position);
      assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
    }
  }

  @Test
  void withoutPicturesTheFooterSaysNoSignatureIsNeeded() {
    String html = render(look("STANDARD", null, PayslipLook.Sections.DEFAULT));

    assertFalse(html.contains("<img"));
    assertFalse(html.contains("Authorised Signatory"));
    assertTrue(html.contains("needs no signature"));
  }

  @Test
  void moneyUsesIndianGrouping() {
    assertEquals("Rs. 12,34,567.50", PayslipPdfService.money(new BigDecimal("1234567.5")));
    assertEquals("", PayslipPdfService.money(null));
  }
}
