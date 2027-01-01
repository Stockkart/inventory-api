package com.inventory.documentservice.preview;

import com.inventory.documentservice.api.PrinterType;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;

/**
 * Previews an invoice for a 2-inch thermal receipt printer: the 3-inch template with its
 * narrow-roll styles on.
 */
@Component
public class Thermal2InchInvoicePreviewRenderer extends AbstractTemplateInvoicePreviewRenderer {

  public Thermal2InchInvoicePreviewRenderer(TemplateEngine templateEngine) {
    super(templateEngine);
  }

  @Override
  protected PrinterType printerType() {
    return PrinterType.THERMAL_2INCH;
  }
}
