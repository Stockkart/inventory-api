package com.inventory.product.rest.dto.request;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Corrections to a purchase invoice's header, keyed from the paper bill.
 *
 * <p>Only the charges on the header and how it should be read; the subtotal, tax and invoice total
 * are worked out from the lines. The lines are not amendable here:
 * they are what the stock was created from, and changing a quantity or a cost after the fact
 * would leave the invoice describing goods the shop never received. A line that is genuinely
 * wrong is a stock correction, which is a different operation with its own trail.
 *
 * <p>Every field is optional. A null field is left as it stands.
 */
@Data
public class AmendVendorPurchaseInvoiceRequest {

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
  /** Whether the line amounts on this bill already include GST. */
  private PurchaseTaxTreatment taxTreatment;

  /**
   * Why the invoice is being changed.
   *
   * <p>Required. An amendment to a filed figure that no one can account for is worse than the
   * wrong figure, because the wrong figure at least has a bill behind it.
   */
  private String reason;
}
