package com.inventory.documentservice.rest.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.inventory.documentservice.api.InvoiceBrandingView;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * Request DTO for credit-note PDF generation (customer sales return or vendor purchase return).
 */
@Data
public class GenerateCreditNoteRequest {
  private String creditNoteNo;
  private String noteDate;
  private String noteTime;
  /** Original tax / purchase invoice this note is against. */
  private String againstInvoiceNo;
  /**
   * Printer layout: {@code NORMAL}, {@code DOT_MATRIX}, {@code THERMAL_3INCH}
   * or {@code THERMAL_2INCH}.
   */
  private String printerType;

  /**
   * Who the other party is relative to the shop: {@code CUSTOMER} or {@code VENDOR}.
   * Affects labels (Bill To / Supplier).
   */
  private String partyRole;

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
  private Boolean showPaymentMethod;
  private Boolean showAmountInWords;
  private Boolean showPack;
  private Boolean showHsn;
  private Boolean showMfg;
  private Boolean showBatch;
  private Boolean showExpiry;
  private Boolean showSignatures;

  private String shopName;
  private String shopAddress;
  private String shopDlNo;
  private String shopFssai;
  private String shopGstin;
  private String shopPhone;
  private String shopEmail;
  private String shopTagline;
  private String shopPan;
  private String placeOfSupply;

  private String partyName;
  private String partyAddress;
  private String partyGstin;
  private String partyPan;
  private String partyPhone;
  private String partyEmail;
  private String partyDlNo;

  private List<CreditNoteItem> items;

  private BigDecimal taxableTotal;
  private BigDecimal sgstAmount;
  private BigDecimal cgstAmount;
  /** IGST, when the note reverses an interstate sale; CGST and SGST are then zero. */
  private BigDecimal igstAmount;
  private boolean interstate;
  private BigDecimal sgstPercent;
  /** The rate IGST was charged at on an interstate note. */
  private BigDecimal igstPercent;
  private BigDecimal cgstPercent;
  private BigDecimal taxTotal;
  private BigDecimal roundOff;
  private BigDecimal grandTotal;

  private String paymentMethod;
  private String amountInWords;
  private String footerNote;
  private String reason;

  /**
   * The shop's logo, signature and watermark for this print, or {@code null}. Set by the server
   * only: it is left out of JSON, so a caller of the document endpoint cannot supply images.
   */
  @JsonIgnore
  private InvoiceBrandingView branding;
}
