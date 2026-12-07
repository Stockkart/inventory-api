package com.inventory.product.rest.dto.response;

import com.inventory.common.constants.ChargeGst;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A purchase invoice's header figures at one point in time, for showing before and after. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceHeaderFiguresDto {
  private BigDecimal lineSubTotal;
  private BigDecimal taxTotal;
  private BigDecimal shippingCharge;
  private BigDecimal otherCharges;
  private BigDecimal overallDiscount;
  private BigDecimal roundOff;
  private BigDecimal invoiceTotal;
  /** EXCLUSIVE or INCLUSIVE; null on a bill recorded before the choice existed. */
  private String taxTreatment;
  private ChargeGst shippingGst;
  private ChargeGst otherChargesGst;
  /** The GST on shipping and other charges, inside the tax total. */
  private BigDecimal chargesTax;
  /** CASH or ONLINE: how a charge recorded only (not on the invoice) was paid. Null = CASH. */
  private String offInvoiceChargesPaidBy;
}
