package com.inventory.documentservice.preview;

import com.inventory.documentservice.domain.DocumentTemplateFamily;
import com.inventory.documentservice.domain.PrintBranding;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.rest.dto.InvoiceTaxRateRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Previews an invoice by rendering the Thymeleaf markup its printer's template describes.
 *
 * <p>Shared by every printer whose preview is page markup. A subclass only names its printer:
 * that decides both whether it answers and which template it renders, so a printer type with no
 * renderer of its own fails in {@code InvoicePdfService} instead of quietly getting another
 * printer's page.
 */
@Slf4j
abstract class AbstractTemplateInvoicePreviewRenderer implements InvoicePreviewRenderer {

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  private final TemplateEngine templateEngine;

  protected AbstractTemplateInvoicePreviewRenderer(TemplateEngine templateEngine) {
    this.templateEngine = templateEngine;
  }

  /** The one printer this renderer previews. */
  protected abstract PrinterType printerType();

  @Override
  public boolean supports(PrinterType printerType) {
    return printerType == printerType();
  }

  @Override
  public String render(GenerateInvoiceRequest request) {
    Context context = prepareTemplateContext(request);
    String templateName = DocumentTemplateFamily.INVOICE.templateFor(printerType());
    log.debug("Rendering invoice HTML with printer type {} -> template {}", printerType(), templateName);
    return templateEngine.process(templateName, context);
  }

  private Context prepareTemplateContext(GenerateInvoiceRequest request) {
    Context context = new Context();

    // Basic invoice data
    context.setVariable("invoiceNo", request.getInvoiceNo() != null ? request.getInvoiceNo() : "");
    context.setVariable("invoiceDate", request.getInvoiceDate() != null ? request.getInvoiceDate() : formatDate(request.getSoldAt()));
    context.setVariable("invoiceTime", request.getInvoiceTime() != null ? request.getInvoiceTime() : formatTime(request.getSoldAt()));
    context.setVariable("billingMode", request.getBillingMode() != null ? request.getBillingMode() : "REGULAR");
    String documentType = request.getDocumentType() != null ? request.getDocumentType() : "SALE";
    String billingMode = request.getBillingMode() != null ? request.getBillingMode() : "REGULAR";
    boolean isEstimate =
        "ESTIMATE".equalsIgnoreCase(documentType) || "BASIC".equalsIgnoreCase(billingMode);
    context.setVariable("documentType", documentType);
    context.setVariable("isEstimate", isEstimate);
    context.setVariable("showSellerDetails", visible(request.getShowSellerDetails()));
    context.setVariable("showShopName", visible(request.getShowShopName()));
    context.setVariable("showShopAddress", visible(request.getShowShopAddress()));
    context.setVariable("showShopTagline", visible(request.getShowShopTagline()));
    context.setVariable("showShopPhone", visible(request.getShowShopPhone()));
    context.setVariable("showShopEmail", visible(request.getShowShopEmail()));
    context.setVariable("showShopGstin", visible(request.getShowShopGstin()));
    context.setVariable("showShopPan", visible(request.getShowShopPan()));
    context.setVariable("showShopDlNo", visible(request.getShowShopDlNo()));
    context.setVariable("showShopFssai", visible(request.getShowShopFssai()));
    context.setVariable("showBuyerDetails", visible(request.getShowBuyerDetails()));
    context.setVariable("showCustomerName", visible(request.getShowCustomerName()));
    context.setVariable("showCustomerAddress", visible(request.getShowCustomerAddress()));
    context.setVariable("showCustomerPhone", visible(request.getShowCustomerPhone()));
    context.setVariable("showCustomerEmail", visible(request.getShowCustomerEmail()));
    context.setVariable("showCustomerGstin", visible(request.getShowCustomerGstin()));
    context.setVariable("showCustomerPan", visible(request.getShowCustomerPan()));
    context.setVariable("showCustomerDlNo", visible(request.getShowCustomerDlNo()));
    context.setVariable("showTaxDetails", request.getShowTaxDetails() == null || request.getShowTaxDetails());
    context.setVariable("showScheme", request.getShowScheme() == null || request.getShowScheme());
    context.setVariable("showPaymentMethod", request.getShowPaymentMethod() == null || request.getShowPaymentMethod());
    context.setVariable("showAmountInWords", request.getShowAmountInWords() == null || request.getShowAmountInWords());
    context.setVariable("showAmountSaved", request.getShowAmountSaved() == null || request.getShowAmountSaved());
    context.setVariable(
        "showAdditionalDiscount",
        request.getShowAdditionalDiscount() == null || request.getShowAdditionalDiscount());
    context.setVariable("showPack", request.getShowPack() == null || request.getShowPack());
    context.setVariable("showHsn", request.getShowHsn() == null || request.getShowHsn());
    context.setVariable("showMfg", request.getShowMfg() == null || request.getShowMfg());
    context.setVariable("showExpiry", request.getShowExpiry() == null || request.getShowExpiry());
    context.setVariable("showBatch", request.getShowBatch() == null || request.getShowBatch());
    context.setVariable("showMrp", request.getShowMrp() == null || request.getShowMrp());
    context.setVariable(
        "showLineDiscount", request.getShowLineDiscount() == null || request.getShowLineDiscount());
    context.setVariable(
        "showSignatures", request.getShowSignatures() == null || request.getShowSignatures());
    context.setVariable("paymentMethod", request.getPaymentMethod());
    // Under the net amount: a split bill's legs, then Customer Paid / Amount Refund when entered.
    boolean showPaymentMethod = request.getShowPaymentMethod() == null || request.getShowPaymentMethod();
    context.setVariable("paymentLegs", showPaymentMethod ? request.getPaymentLegs() : List.of());
    context.setVariable(
        "showCashLines",
        (request.getShowCashReceived() == null || request.getShowCashReceived())
            && request.getCashReceived() != null);
    context.setVariable("tokenNo", visible(request.getShowTokenNo()) ? request.getTokenNo() : null);
    context.setVariable("cashDueNow", request.getCashDueNow());
    context.setVariable("cashReceived", request.getCashReceived());
    context.setVariable("changeReturned", request.getChangeReturned());

    // Shop/Seller details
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

    // Customer/Buyer details
    context.setVariable("customerName", request.getCustomerName());
    context.setVariable("customerAddress", request.getCustomerAddress());
    context.setVariable("customerDlNo", request.getCustomerDlNo());
    context.setVariable("customerGstin", request.getCustomerGstin());
    context.setVariable("customerPan", request.getCustomerPan());
    context.setVariable("customerPhone", request.getCustomerPhone());
    context.setVariable("customerEmail", request.getCustomerEmail());

    // Items
    context.setVariable("items", request.getItems());

    // Totals
    BigDecimal subTotal = request.getSubTotal() != null ? request.getSubTotal() : BigDecimal.ZERO;
    BigDecimal taxTotal = request.getTaxTotal() != null ? request.getTaxTotal() : BigDecimal.ZERO;
    BigDecimal grandTotal = request.getGrandTotal() != null ? request.getGrandTotal() : BigDecimal.ZERO;
    context.setVariable("subTotal", subTotal);
    context.setVariable("discountTotal", request.getDiscountTotal() != null ? request.getDiscountTotal() : BigDecimal.ZERO);
    context.setVariable("additionalDiscountTotal", request.getSaleAdditionalDiscountTotal() != null ? request.getSaleAdditionalDiscountTotal() : BigDecimal.ZERO);
    context.setVariable("sgstAmount", request.getSgstAmount() != null ? request.getSgstAmount() : BigDecimal.ZERO);
    context.setVariable("cgstAmount", request.getCgstAmount() != null ? request.getCgstAmount() : BigDecimal.ZERO);
    context.setVariable("sgstPercent", request.getSgstPercent() != null ? request.getSgstPercent() : BigDecimal.valueOf(2.5));
    context.setVariable("igstAmount",
        request.getIgstAmount() != null ? request.getIgstAmount() : BigDecimal.ZERO);
    context.setVariable("interstate", request.isInterstate());
    context.setVariable("cgstPercent", request.getCgstPercent() != null ? request.getCgstPercent() : BigDecimal.valueOf(2.5));
    context.setVariable("taxTotal", taxTotal);
    // With per-rate rows the taxable value is theirs, so the round-off printed beneath it is not
    // also folded into it; without them it is what is left of the total once tax is taken out.
    List<InvoiceTaxRateRow> taxRateRows = request.getTaxRateRows() != null ? request.getTaxRateRows() : List.of();
    context.setVariable("taxableAmount", taxRateRows.isEmpty()
        ? grandTotal.subtract(taxTotal).max(BigDecimal.ZERO)
        : taxRateRows.stream().map(InvoiceTaxRateRow::getTaxableValue).reduce(BigDecimal.ZERO, BigDecimal::add));
    context.setVariable("taxRateRows", taxRateRows);
    context.setVariable("voucherLines", request.getVoucherLines());
    context.setVariable("roundOff", request.getRoundOff() != null ? request.getRoundOff() : BigDecimal.ZERO);
    context.setVariable("deliveryCharge", request.getDeliveryCharge() != null ? request.getDeliveryCharge() : BigDecimal.ZERO);
    context.setVariable("otherCharges", request.getOtherCharges() != null ? request.getOtherCharges() : BigDecimal.ZERO);
    context.setVariable("grandTotal", grandTotal);
    context.setVariable("totalMRPAmount", request.getTotalMRPAmount() != null ? request.getTotalMRPAmount() : BigDecimal.ZERO);
    context.setVariable("totalAmountSaved", request.getTotalAmountSaved() != null ? request.getTotalAmountSaved() : BigDecimal.ZERO);

    // Additional fields
    context.setVariable("amountInWords", request.getAmountInWords());
    context.setVariable("footerNote", request.getFooterNote());

    // Logo, signature, watermark: only what this printer shows
    PrintBranding.apply(context, request.getBranding(), printerType());
    context.setVariable("narrowRoll", printerType() == PrinterType.THERMAL_2INCH);

    return context;
  }

  private String formatDate(Instant instant) {
    if (instant == null) {
      return "";
    }
    LocalDateTime dateTime = LocalDateTime.ofInstant(instant, IST);
    return dateTime.format(DateTimeFormatter.ofPattern("dd-MM-yyyy"));
  }

  private String formatTime(Instant instant) {
    if (instant == null) {
      return "";
    }
    LocalDateTime dateTime = LocalDateTime.ofInstant(instant, IST);
    return dateTime.format(DateTimeFormatter.ofPattern("hh:mm a"));
  }

  private static boolean visible(Boolean flag) {
    return flag == null || flag;
  }
}
