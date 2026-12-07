package com.inventory.product.domain.model;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "vendor_purchase_invoices")
@CompoundIndex(
    name = "uniq_shop_vendor_invoice_no",
    def = "{'shopId': 1, 'vendorId': 1, 'invoiceNo': 1}",
    unique = true)
public class VendorPurchaseInvoice {

  @Id
  private String id;
  /** System-wide unique money transaction id (UUID). */
  @Indexed(unique = true, sparse = true)
  private String txnId;
  private String shopId;
  private String vendorId;
  private String invoiceNo;
  private Instant invoiceDate;
  private BigDecimal lineSubTotal;
  private BigDecimal taxTotal;
  private BigDecimal shippingCharge;
  private BigDecimal otherCharges;
  /** How the supplier charged GST on the shipping charge; null (older bills) means none. */
  private ChargeGst shippingGst;
  /** How the supplier charged GST on the other charges; null (older bills) means none. */
  private ChargeGst otherChargesGst;
  /**
   * The GST on shipping and other charges together, already inside {@link #taxTotal}. Null or
   * zero when neither carried GST.
   */
  private BigDecimal chargesTax;
  /**
   * How a charge marked "recorded only" ({@code OFF_INVOICE}) was paid by the shop: CASH or
   * ONLINE. Null = CASH. Irrelevant while both charges are on the invoice.
   */
  private String offInvoiceChargesPaidBy;
  /** Bill-level discount (₹); reduces payable total and capitalized goods value. */
  private BigDecimal overallDiscount;
  private BigDecimal roundOff;
  private BigDecimal invoiceTotal;
  private String paymentMethod;
  private BigDecimal paidAmount;
  /**
   * Whether the line amounts on this bill already contain GST.
   *
   * <p>Null on every invoice recorded before the distinction was captured, and read as
   * {@code EXCLUSIVE} — the assumption those documents were written under, so their reported
   * figures do not move.
   */
  private PurchaseTaxTreatment taxTreatment;

  /**
   * Whether the goods came from a supplier in another state, so the tax is IGST rather than
   * CGST + SGST. Decided once, at stock-in, from where the supplier and the shop are; the ledger,
   * the GST returns and any return of the goods read this instead of deciding again. Null on
   * invoices recorded before it was captured — those are placed on read, as they always were.
   */
  private Boolean interstate;

  /**
   * True when invoice number was generated (AUTO-*) because the user did not enter one.
   * User-entered invoices are non-synthetic.
   */
  private Boolean synthetic;
  /** Former inventory lot id (LOT-*) after data migration, for support only. */
  private String legacyLotId;
  private List<VendorPurchaseInvoiceLine> lines = new ArrayList<>();
  private Instant createdAt;
  private String createdByUserId;

  // --- Amendment trail ------------------------------------------------------
  // A purchase invoice is evidence for an input credit, so a figure that changes
  // after the fact has to say who changed it and why. Without that an amended
  // invoice and a mis-keyed one look identical at filing time.

  /** When the header was last corrected against the paper bill. */
  private Instant amendedAt;
  private String amendedByUserId;
  /** Why it was corrected -- required at the point of amendment. */
  private String amendmentReason;

  /**
   * The journal source id of this invoice's live ledger entry. Null means the entry stock-in
   * posted, keyed by the invoice id. An amendment reverses the live entry and posts a fresh one
   * under a new key, since the ledger keeps one entry per source id and a reversed entry keeps
   * its key.
   */
  private String ledgerSourceId;
  /** The header as it stood before the most recent amendment. */
  private AmendedHeaderSnapshot previousHeader;

  /**
   * What the header said before it was amended.
   *
   * <p>One level deep on purpose. This is a record of what was reported, not a full history:
   * a second amendment means the first was already wrong, and keeping a chain of wrong figures
   * invites reading the wrong one. Where a full history is wanted the journal is the place for
   * it, not the invoice.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AmendedHeaderSnapshot {
    private BigDecimal lineSubTotal;
    private BigDecimal taxTotal;
    private BigDecimal shippingCharge;
    private BigDecimal otherCharges;
    private BigDecimal overallDiscount;
    private BigDecimal roundOff;
    private BigDecimal invoiceTotal;
    private PurchaseTaxTreatment taxTreatment;
    private ChargeGst shippingGst;
    private ChargeGst otherChargesGst;
    private BigDecimal chargesTax;
    private String offInvoiceChargesPaidBy;
  }
}
