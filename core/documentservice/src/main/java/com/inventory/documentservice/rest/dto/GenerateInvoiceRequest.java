package com.inventory.documentservice.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.inventory.documentservice.api.InvoiceBrandingView;
import lombok.Data;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Request DTO for invoice generation.
 * Contains all fields needed for invoice PDF generation.
 */
@Data
public class GenerateInvoiceRequest {
  // Invoice basic info
  private String invoiceNo;
  private String invoiceDate;
  private String invoiceTime;
  private String billingMode;
  /**
   * {@code SALE} or {@code ESTIMATE}. When ESTIMATE, templates show Estimate header even for
   * REGULAR (taxed) billing.
   */
  private String documentType;
  /**
   * Printer layout: {@code NORMAL}, {@code DOT_MATRIX}, or {@code THERMAL_3INCH}.
   * Resolved via {@link com.inventory.documentservice.api.PrinterType}.
   */
  private String printerType;
  private Boolean showSellerDetails;
  private Boolean showShopName;
  private Boolean showShopAddress;
  private Boolean showShopTagline;
  private Boolean showShopPhone;
  private Boolean showShopEmail;
  private Boolean showShopGstin;
  private Boolean showShopPan;
  private Boolean showShopDlNo;
  private Boolean showShopFssai;
  private Boolean showBuyerDetails;
  private Boolean showCustomerName;
  private Boolean showCustomerAddress;
  private Boolean showCustomerPhone;
  private Boolean showCustomerEmail;
  private Boolean showCustomerGstin;
  private Boolean showCustomerPan;
  private Boolean showCustomerDlNo;
  private Boolean showTaxDetails;
  /** When false, SCHEME column is hidden (e.g. for retailer shops). */
  private Boolean showScheme;
  private Boolean showPaymentMethod;
  private Boolean showAmountInWords;
  private Boolean showAmountSaved;
  private Boolean showAdditionalDiscount;
  private Boolean showPack;
  private Boolean showHsn;
  private Boolean showMfg;
  private Boolean showExpiry;
  private Boolean showBatch;
  private Boolean showMrp;
  private Boolean showLineDiscount;
  private Boolean showSignatures;

  // Shop/Seller information
  private String shopName;
  private String shopAddress;
  private String shopDlNo;
  private String shopFssai;
  private String shopGstin;
  private String shopPhone;
  private String shopEmail;
  private String shopTagline; // Optional: Shop tagline, banner word, or highlight text
  /** Seller PAN (stored or derived from GSTIN). */
  private String shopPan;
  /** Place of supply (typically shop state) for tax invoices. */
  private String placeOfSupply;
  
  // Customer/Buyer information
  private String customerName;
  private String customerAddress;
  private String customerDlNo;
  private String customerGstin;
  private String customerPan;
  private String customerPhone;
  private String customerEmail;
  
  // Invoice items
  private List<InvoiceItem> items;
  
  // Totals and calculations
  private BigDecimal subTotal;
  private BigDecimal discountTotal;
  private BigDecimal saleAdditionalDiscountTotal;
  private BigDecimal sgstAmount;
  private BigDecimal cgstAmount;
  private BigDecimal sgstPercent;
  private BigDecimal cgstPercent;
  /**
   * IGST, charged instead of SGST + CGST when the supply crosses a state border.
   *
   * <p>The invoice has to print the head the tax was actually charged under: a customer can only
   * claim a credit under the head their copy states, and a bill showing CGST and SGST on an
   * interstate supply cannot be matched against the supplier's return.
   */
  private BigDecimal igstAmount;
  /** True when the sale was billed as an interstate supply: print IGST columns and rows, not CGST/SGST. */
  private boolean interstate;
  private BigDecimal taxTotal;
  // One row per GST rate on the invoice. Empty when no line carries tax, in which case the
  // single SGST/CGST amounts above are printed as before.
  private List<InvoiceTaxRateRow> taxRateRows;
  /**
   * Charges the shop added to the bill, before GST; null or zero prints nothing. Their GST is
   * already inside the tax rows / amounts above, so they print as plain rows after the discount.
   */
  private BigDecimal deliveryCharge;
  private BigDecimal otherCharges;
  private BigDecimal roundOff;
  private BigDecimal grandTotal;
  private BigDecimal totalMRPAmount; // Sum of all MRPs (maximumRetailPrice * quantity)
  private BigDecimal totalAmountSaved; // totalMRPAmount - grandTotal
  
  // Additional fields
  private String paymentMethod;
  private String amountInWords;
  private String footerNote;
  
  // Legacy fields (for backward compatibility)
  private Instant soldAt;

  /**
   * The shop's logo, signature and watermark for this print, or {@code null}. Set by the server
   * only: it is left out of JSON, so a caller of the document endpoint cannot supply images.
   */
  @JsonIgnore
  private InvoiceBrandingView branding;
}
