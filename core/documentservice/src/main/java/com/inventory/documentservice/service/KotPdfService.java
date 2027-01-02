package com.inventory.documentservice.service;

import com.inventory.documentservice.domain.DocumentTemplateFamily;
import com.inventory.documentservice.api.KotStamp;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.rest.dto.GenerateKotRequest;
import com.inventory.documentservice.rest.dto.KotItem;
import com.inventory.documentservice.utils.constants.DocumentMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.io.IOException;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Kitchen Order Ticket rendering.
 *
 * <p>Mirrors {@link InvoicePdfService}, minus everything commercial: a KOT carries no price, tax,
 * total or GSTIN. The kitchen never sees money.
 *
 * <p>Dependencies are constructor-injected rather than field-injected so the service can be unit
 * tested without booting an application context.
 */
@Service
@Slf4j
public class KotPdfService {

  private static final float PROBE_MM = 600f;

  private static final float TWO_INCH_MIN_MM = 60f;

  /** Seen on a HOP-H58: a one-item ticket prints nothing at 46mm or 60mm and prints at 88mm; two items print at 60mm. */
  private static final float TWO_INCH_ONE_ITEM_MIN_MM = 88f;

  private final TemplateEngine templateEngine;
  private final HtmlToPdfConverter htmlToPdfConverter;
  private final MetricsWrapper metrics;

  public KotPdfService(
      TemplateEngine templateEngine,
      HtmlToPdfConverter htmlToPdfConverter,
      MetricsWrapper metrics) {
    this.templateEngine = templateEngine;
    this.htmlToPdfConverter = htmlToPdfConverter;
    this.metrics = metrics;
  }

  /**
   * The first PDF after a start takes about two seconds longer (fonts, template, class loading), so
   * that one is made here and not while a kitchen waits.
   */
  @EventListener(ApplicationReadyEvent.class)
  public void warmUp() {
    try {
      KotItem item = new KotItem();
      item.setName("Warm-up");
      item.setQuantity(1);
      GenerateKotRequest request = new GenerateKotRequest();
      request.setKotNo(1);
      request.setRoundNo(1);
      request.setDepartment("KITCHEN");
      request.setItems(List.of(item));
      request.setRoll(PrinterType.THERMAL_2INCH);
      renderPdf(request);
    } catch (Exception e) {
      log.warn("PDF warm-up failed: {}", e.getMessage(), e);
    }
  }

  public byte[] generateKotPdf(GenerateKotRequest request) {
    try {
      byte[] pdf = renderPdf(request);
      metrics.record(
          DocumentMetricsConstants.GENERATED_TOTAL,
          1,
          "module",
          DocumentMetricsConstants.MODULE,
          "operation",
          "kot_pdf");
      return pdf;
    } catch (Exception e) {
      log.error("Error generating KOT PDF: {}", e.getMessage(), e);
      throw new RuntimeException("Failed to generate KOT PDF", e);
    }
  }

  private byte[] renderPdf(GenerateKotRequest request) throws IOException {
    if (roll(request) != PrinterType.THERMAL_2INCH) {
      return htmlToPdfConverter.convertToRoll(mm -> renderKotHtml(request, mm), PROBE_MM);
    }
    return htmlToPdfConverter.convertToRoll(
        mm -> renderKotHtml(request, mm),
        PROBE_MM,
        request.getItems() != null && request.getItems().size() > 1
            ? TWO_INCH_MIN_MM
            : TWO_INCH_ONE_ITEM_MIN_MM);
  }

  /** Kept public for preview and tests, matching InvoicePdfService. */
  public String renderKotHtml(GenerateKotRequest request) {
    return renderKotHtml(request, PROBE_MM);
  }

  private String renderKotHtml(GenerateKotRequest request, float pageHeightMm) {
    Context context = new Context();
    context.setVariable("kotNo", request.getKotNo());
    context.setVariable("orderNo", request.getOrderNo());
    context.setVariable("orderType", request.getOrderType());
    context.setVariable("tableLabel", request.getTableLabel());
    context.setVariable("tokenNo", request.getTokenNo());
    context.setVariable("department", request.getDepartment());
    context.setVariable("roundNo", request.getRoundNo());
    context.setVariable("printedAt", request.getPrintedAt());
    context.setVariable("stewardName", request.getStewardName());
    context.setVariable("items", request.getItems() != null ? request.getItems() : List.of());
    KotStamp stamp = request.getStamp() != null ? request.getStamp() : KotStamp.NONE;
    // Two variables on purpose: the template branches on the stable name, prints the label.
    context.setVariable("stamp", stamp.name());
    context.setVariable("stampLabel", stamp.getLabel());
    context.setVariable("voidReason", request.getVoidReason());
    context.setVariable("pageHeightMm", String.format(java.util.Locale.ROOT, "%.1f", pageHeightMm));

    PrinterType roll = roll(request);
    context.setVariable("pageWidthMm", roll.rollWidthMm());
    context.setVariable("narrowRoll", roll == PrinterType.THERMAL_2INCH);

    String template = DocumentTemplateFamily.KOT.templateFor(roll);
    log.debug("Rendering KOT {} for {} with stamp {}", request.getKotNo(), request.getDepartment(), stamp);
    return templateEngine.process(template, context);
  }

  private static PrinterType roll(GenerateKotRequest request) {
    return request.getRoll() != null ? request.getRoll() : PrinterType.THERMAL_3INCH;
  }
}
