package com.inventory.documentservice.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.inventory.documentservice.api.InvoiceBrandingView;
import lombok.Data;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Request DTO for invoice generation.
 * Contains all fields needed for invoice PDF generation.
 */
@Data
public class GenerateInvoiceRequest {
  // Invoice basic info
  private String invoiceNo;
  /** Cafe's daily order token, printed on the 3-inch bill; null when the bill has none. */
  private String tokenNo;
  private String invoiceDate;
  private String invoiceTime;
  private String billingMode;
  /**
   * {@code SALE} or {@code ESTIMATE}. When ESTIMATE, templates show Estimate header even for
   * REGULAR (taxed) billing.
   */
  private String documentType;
  /**
   * Printer layout: {@code NORMAL}, {@code DOT_MATRIX}, {@code THERMAL_3INCH}
   * or {@code THERMAL_2INCH}.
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
  /** Print Customer Paid / Amount Refund (and Cash due now) when cashReceived is set. Null = on. */
  private Boolean showCashReceived;
  /** Print the token on the 3-inch and A4 bills when tokenNo is set. Null = on. */
  private Boolean showTokenNo;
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
  /** Empty without a voucher. */
  private List<VoucherLine> voucherLines;

  /** A voucher and the rupees it took off, GST included; already inside the totals. */
  @lombok.Data
  @lombok.NoArgsConstructor
  @lombok.AllArgsConstructor
  public static class VoucherLine {
    private String code;
    private BigDecimal amount;
  }
  private BigDecimal roundOff;
  private BigDecimal grandTotal;
  private BigDecimal totalMRPAmount; // Sum of all MRPs (maximumRetailPrice * quantity)
  private BigDecimal totalAmountSaved; // totalMRPAmount - grandTotal
  
  // Additional fields
  private String paymentMethod;
  /** The bill's legs as settled (cash includes a QR table's prepaid cash). Null on old bills. */
  private BigDecimal cashAmount;
  private BigDecimal onlineAmount;
  private BigDecimal creditAmount;
  /** What the customer handed over for the counter's cash, when entered; null = exact cash. */
  private BigDecimal cashReceived;
  /** Change handed back; null when cashReceived is null. */
  private BigDecimal changeReturned;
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

  /** One printed payment leg. */
  public record PaymentLeg(String label, BigDecimal amount) {}

  /** The legs with money on them, only when there are two or more (a split bill); else empty. */
  @JsonIgnore
  public List<PaymentLeg> getPaymentLegs() {
    List<PaymentLeg> legs = new ArrayList<>();
    addLeg(legs, "Cash", cashAmount);
    addLeg(legs, "Online", onlineAmount);
    addLeg(legs, "Credit", creditAmount);
    return legs.size() > 1 ? legs : List.of();
  }

  /**
   * The cash collected at the counter, printed above Customer Paid only when it differs from the
   * bill's cash leg (a QR table bill whose guest prepaid cash), so the printed figures add up.
   */
  @JsonIgnore
  public BigDecimal getCashDueNow() {
    if (cashReceived == null || changeReturned == null) {
      return null;
    }
    BigDecimal due = cashReceived.subtract(changeReturned);
    return cashAmount != null && due.compareTo(cashAmount) == 0 ? null : due;
  }

  private static void addLeg(List<PaymentLeg> legs, String label, BigDecimal amount) {
    if (amount != null && amount.signum() > 0) {
      legs.add(new PaymentLeg(label, amount));
    }
  }
}
