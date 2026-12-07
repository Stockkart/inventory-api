package com.inventory.product.rest.dto.request;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Optional vendor invoice header for bulk stock registration. When omitted, behavior is unchanged.
 *
 * <p>The line subtotal, tax total and invoice total are stored as sent; the stock-in screen sends
 * the figures the server's bill preview gave it. Any of the three left out is worked out from the
 * lines.
 */
@Data
public class VendorPurchaseInvoiceRequest {

  private String invoiceNo;
  private Instant invoiceDate;
  private BigDecimal lineSubTotal;
  private BigDecimal taxTotal;
  private BigDecimal shippingCharge;
  private BigDecimal otherCharges;
  /**
   * How GST was charged on the shipping charge and on the other charges. Omitted means "as this
   * vendor usually bills", and no GST when nothing is remembered.
   */
  private ChargeGst shippingGst;
  private ChargeGst otherChargesGst;
  /** CASH or ONLINE: how a charge recorded only (not on the invoice) was paid. Null = CASH. */
  private String offInvoiceChargesPaidBy;
  /** Bill-level discount in currency units (not %). */
  private BigDecimal overallDiscount;
  private BigDecimal roundOff;
  private BigDecimal invoiceTotal;
  /** CASH | ONLINE | CREDIT (defaults to CASH when omitted). */
  private String paymentMethod;
  /** Optional paid-now amount for split credit purchases. */
  private BigDecimal paidAmount;
  /**
   * Whether the line amounts on this bill already include GST.
   *
   * <p>INCLUSIVE for a supplier who bills at MRP, EXCLUSIVE for one who quotes a rate and adds
   * the tax. Omitted means EXCLUSIVE, which is what every path assumed before the distinction
   * was recorded.
   */
  private PurchaseTaxTreatment taxTreatment;
  /**
   * True when the operator has read the bill and confirms its tax treatment although the rows'
   * cost against MRP says otherwise. Without it such a bill is refused, so the choice is never
   * saved unseen.
   */
  private Boolean confirmTaxTreatment;
}
