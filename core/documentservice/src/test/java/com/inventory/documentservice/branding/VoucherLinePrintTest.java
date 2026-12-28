package com.inventory.documentservice.branding;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.preview.DotMatrixInvoicePreviewRenderer;
import com.inventory.documentservice.preview.NormalInvoicePreviewRenderer;
import com.inventory.documentservice.preview.Thermal3InchInvoicePreviewRenderer;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.service.InvoiceTextRenderer;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.thymeleaf.TemplateEngine;

/** A voucher prints its code and amount on a line of its own on every bill format. */
class VoucherLinePrintTest {

  private final TemplateEngine engine = PrintFixtures.templateEngine();

  private String[] allFormats(GenerateInvoiceRequest r) {
    return new String[] {
      new NormalInvoicePreviewRenderer(engine).render(r),
      new Thermal3InchInvoicePreviewRenderer(engine).render(r),
      new DotMatrixInvoicePreviewRenderer(new InvoiceTextRenderer()).render(r),
      new InvoiceTextRenderer().render(r)
    };
  }

  private static String flat(String out) {
    return out.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ");
  }

  @Test
  void codeAndAmountPrintEverywhereWithTaxDetailsOnAndOff() {
    for (boolean tax : new boolean[] {true, false}) {
      GenerateInvoiceRequest r = PrintFixtures.invoice(2);
      r.setShowTaxDetails(tax);
      r.setVoucherLines(List.of(new GenerateInvoiceRequest.VoucherLine("TEA20", new BigDecimal("20"))));
      for (String out : allFormats(r)) {
        assertTrue(flat(out).contains("Voucher TEA20: Rs. 20.00 off"), out);
      }
    }
  }

  @Test
  void aBillWithoutAVoucherPrintsNoVoucherLine() {
    for (String out : allFormats(PrintFixtures.invoice(2))) {
      assertFalse(out.contains("Voucher"), out);
    }
  }
}
