package com.inventory.documentservice.service.receipt;

import com.inventory.documentservice.api.PlanReceiptDocument;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.service.PdfFont;
import com.inventory.documentservice.utils.constants.DocumentMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Plan payment receipt PDF: Thymeleaf template {@code templates/plan/payment-receipt.html} rendered
 * through {@link HtmlToPdfConverter}, with the StockKart logo and the embedded Noto Sans (so the
 * rupee sign prints). One A4 page; nothing is stored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanReceiptPdfService {

  static final String TEMPLATE = "plan/payment-receipt";
  private static final String FONT_REGULAR = "/fonts/NotoSans-Regular.ttf";
  private static final String FONT_BOLD = "/fonts/NotoSans-Bold.ttf";
  private static final String LOGO = "/images/stockkart-logo.png";

  private final TemplateEngine templateEngine;
  private final HtmlToPdfConverter htmlToPdfConverter;
  private final MetricsWrapper metrics;

  /** @return the PDF bytes */
  public byte[] pdf(PlanReceiptDocument document) {
    try {
      byte[] pdf = htmlToPdfConverter.convert(html(document), List.of(
          new PdfFont("Noto Sans", 400, () -> resource(FONT_REGULAR)),
          new PdfFont("Noto Sans", 700, () -> resource(FONT_BOLD))));
      metrics.record(DocumentMetricsConstants.GENERATED_TOTAL, 1,
          "module", DocumentMetricsConstants.MODULE, "operation", "plan_receipt_pdf");
      return pdf;
    } catch (Exception e) {
      // exception class only: a template error can quote the receipt's values
      log.error("Error generating plan receipt PDF: {}", e.getClass().getSimpleName());
      throw new IllegalStateException("Failed to generate plan receipt PDF", e);
    }
  }

  /** The receipt as HTML (also what the PDF renders). */
  public String html(PlanReceiptDocument document) {
    Context context = new Context();
    context.setVariable("view", document);
    context.setVariable("logoDataUri", logoDataUri());
    return templateEngine.process(TEMPLATE, context);
  }

  private static InputStream resource(String path) {
    return PlanReceiptPdfService.class.getResourceAsStream(path);
  }

  private static String logoDataUri() {
    try (InputStream in = resource(LOGO)) {
      return "data:image/png;base64," + Base64.getEncoder().encodeToString(in.readAllBytes());
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the StockKart logo", e);
    }
  }
}
