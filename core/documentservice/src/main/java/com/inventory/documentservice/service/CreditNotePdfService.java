package com.inventory.documentservice.service;

import com.inventory.documentservice.domain.DocumentTemplateFamily;
import com.inventory.documentservice.domain.PrintBranding;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.utils.constants.DocumentMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.math.BigDecimal;

/**
 * Generates credit-note PDFs using Thymeleaf templates and OpenHTMLToPDF.
 */
@Service
@Slf4j
public class CreditNotePdfService {

  @Autowired
  private TemplateEngine templateEngine;

  @Autowired
  private HtmlToPdfConverter htmlToPdfConverter;

  @Autowired
  private MetricsWrapper metrics;

  public byte[] generateCreditNotePdf(GenerateCreditNoteRequest request) {
    try {
      log.debug("Generating credit note PDF: {}", request != null ? request.getCreditNoteNo() : null);
      String html = renderCreditNoteHtml(request);
      PrinterType printer =
          PrinterType.from(request != null ? request.getPrinterType() : null);
      byte[] pdf =
          printer.isRoll()
              ? htmlToPdfConverter.convertToRoll(
                  mm -> RollPage.sized(html, printer.rollWidthMm(), mm), RollPage.MAX_BILL_MM)
              : htmlToPdfConverter.convert(html);
      metrics.record(
          DocumentMetricsConstants.GENERATED_TOTAL,
          1,
          "module",
          DocumentMetricsConstants.MODULE,
          "operation",
          "credit_note_pdf");
      return pdf;
    } catch (Exception e) {
      log.error("Error generating credit note PDF: {}", e.getMessage(), e);
      throw new RuntimeException("Failed to generate credit note PDF", e);
    }
  }

  public String renderCreditNoteHtml(GenerateCreditNoteRequest request) {
    Context context = prepareTemplateContext(request);
    PrinterType printerType = PrinterType.from(request != null ? request.getPrinterType() : null);
    // Logo, signature, watermark: only what this printer shows
    PrintBranding.apply(context, request != null ? request.getBranding() : null, printerType);
    context.setVariable("narrowRoll", printerType == PrinterType.THERMAL_2INCH);
    String templateName = DocumentTemplateFamily.CREDIT_NOTE.templateFor(printerType);
    log.debug(
        "Rendering credit note HTML with printer type {} → template {}", printerType, templateName);
    return templateEngine.process(templateName, context);
  }

  private Context prepareTemplateContext(GenerateCreditNoteRequest request) {
    Context context = new Context();
    if (request == null) {
      request = new GenerateCreditNoteRequest();
    }

    context.setVariable("creditNoteNo", nullToEmpty(request.getCreditNoteNo()));
    context.setVariable("noteDate", nullToEmpty(request.getNoteDate()));
    context.setVariable("noteTime", nullToEmpty(request.getNoteTime()));
    context.setVariable("againstInvoiceNo", nullToEmpty(request.getAgainstInvoiceNo()));
    context.setVariable(
        "partyRole",
        request.getPartyRole() != null && !request.getPartyRole().isBlank()
            ? request.getPartyRole().trim().toUpperCase()
            : "CUSTOMER");
    boolean vendorNote = "VENDOR".equals(context.getVariable("partyRole"));
    // The columns differ by role: a debit note states a cost and a price to retail, a credit
    // note a selling price. The template cannot infer which document it is rendering.
    context.setVariable("vendorNote", vendorNote);
    context.setVariable("documentTitle", vendorNote ? "Debit Note" : "Credit Note");
    context.setVariable(
        "documentNoLabel", vendorNote ? "Debit Note No." : "Credit Note No.");
    context.setVariable(
        "documentAmountLabel", vendorNote ? "Debit Note Amount" : "Credit Note Amount");
    context.setVariable(
        "documentAmountLabelShort", vendorNote ? "Debit Note Amt" : "Credit Note Amt");
    context.setVariable("documentNoShort", vendorNote ? "DN" : "CN");

    context.setVariable(
        "showSellerDetails", visible(request.getShowSellerDetails()));
    context.setVariable("showShopName", visible(request.getShowShopName()));
    context.setVariable("showShopAddress", visible(request.getShowShopAddress()));
    context.setVariable("showShopTagline", visible(request.getShowShopTagline()));
    context.setVariable("showShopPhone", visible(request.getShowShopPhone()));
    context.setVariable("showShopEmail", visible(request.getShowShopEmail()));
    context.setVariable("showShopGstin", visible(request.getShowShopGstin()));
    context.setVariable("showShopPan", visible(request.getShowShopPan()));
    context.setVariable("showShopDlNo", visible(request.getShowShopDlNo()));
    context.setVariable("showShopFssai", visible(request.getShowShopFssai()));
    context.setVariable(
        "showBuyerDetails", visible(request.getShowBuyerDetails()));
    context.setVariable("showCustomerName", visible(request.getShowCustomerName()));
    context.setVariable("showCustomerAddress", visible(request.getShowCustomerAddress()));
    context.setVariable("showCustomerPhone", visible(request.getShowCustomerPhone()));
    context.setVariable("showCustomerEmail", visible(request.getShowCustomerEmail()));
    context.setVariable("showCustomerGstin", visible(request.getShowCustomerGstin()));
    context.setVariable("showCustomerPan", visible(request.getShowCustomerPan()));
    context.setVariable("showCustomerDlNo", visible(request.getShowCustomerDlNo()));
    context.setVariable(
        "showTaxDetails", request.getShowTaxDetails() == null || request.getShowTaxDetails());
    context.setVariable(
        "showPaymentMethod",
        request.getShowPaymentMethod() == null || request.getShowPaymentMethod());
    context.setVariable(
        "showAmountInWords",
        request.getShowAmountInWords() == null || request.getShowAmountInWords());
    context.setVariable("showPack", request.getShowPack() == null || request.getShowPack());
    context.setVariable("showHsn", request.getShowHsn() == null || request.getShowHsn());
    context.setVariable("showMfg", request.getShowMfg() == null || request.getShowMfg());
    context.setVariable("showBatch", request.getShowBatch() == null || request.getShowBatch());
    context.setVariable("showExpiry", request.getShowExpiry() == null || request.getShowExpiry());
    context.setVariable(
        "showSignatures", request.getShowSignatures() == null || request.getShowSignatures());
    context.setVariable("paymentMethod", request.getPaymentMethod());
    context.setVariable("reason", nullToEmpty(request.getReason()));

    context.setVariable("shopName", request.getShopName());
    context.setVariable("shopAddress", request.getShopAddress());
    context.setVariable("shopDlNo", request.getShopDlNo());
    context.setVariable("shopFssai", request.getShopFssai());
    context.setVariable("shopGstin", request.getShopGstin());
    context.setVariable("shopPhone", request.getShopPhone());
    context.setVariable("shopEmail", request.getShopEmail());
    context.setVariable("shopTagline", request.getShopTagline());
    context.setVariable("shopPan", request.getShopPan());
    context.setVariable("placeOfSupply", request.getPlaceOfSupply());

    context.setVariable("partyName", request.getPartyName());
    context.setVariable("partyAddress", request.getPartyAddress());
    context.setVariable("partyGstin", request.getPartyGstin());
    context.setVariable("partyPan", request.getPartyPan());
    context.setVariable("partyPhone", request.getPartyPhone());
    context.setVariable("partyEmail", request.getPartyEmail());
    context.setVariable("partyDlNo", request.getPartyDlNo());

    context.setVariable("items", request.getItems());

    BigDecimal taxableTotal = nz(request.getTaxableTotal());
    BigDecimal taxTotal = nz(request.getTaxTotal());
    BigDecimal grandTotal = nz(request.getGrandTotal());
    context.setVariable("taxableTotal", taxableTotal);
    context.setVariable("sgstAmount", nz(request.getSgstAmount()));
    context.setVariable("cgstAmount", nz(request.getCgstAmount()));
    context.setVariable("interstate", request.isInterstate());
    context.setVariable(
        "sgstPercent",
        request.getSgstPercent() != null ? request.getSgstPercent() : BigDecimal.valueOf(2.5));
    context.setVariable(
        "cgstPercent",
        request.getCgstPercent() != null ? request.getCgstPercent() : BigDecimal.valueOf(2.5));
    context.setVariable("taxTotal", taxTotal);
    // A note that credits an interstate supply reverses IGST, and shows that head instead of
    // the two halves rather than beside them.
    BigDecimal igstAmount = nz(request.getIgstAmount());
    context.setVariable("igstAmount", igstAmount);
    context.setVariable(
        "igstPercent",
        request.getIgstPercent() != null ? request.getIgstPercent() : BigDecimal.ZERO);
    boolean anyIgst = igstAmount.signum() > 0
        || (request.getItems() != null
            && request.getItems().stream()
                .anyMatch(i -> i.getIgstAmount() != null && i.getIgstAmount().signum() > 0));
    context.setVariable("anyIgst", anyIgst);
    context.setVariable("roundOff", nz(request.getRoundOff()));
    context.setVariable("grandTotal", grandTotal);

    context.setVariable("amountInWords", request.getAmountInWords());
    context.setVariable("footerNote", request.getFooterNote());

    return context;
  }

  private static String nullToEmpty(String value) {
    return value != null ? value : "";
  }

  private static BigDecimal nz(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private static boolean visible(Boolean flag) {
    return flag == null || flag;
  }
}
