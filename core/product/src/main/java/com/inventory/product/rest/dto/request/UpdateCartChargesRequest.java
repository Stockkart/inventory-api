package com.inventory.product.rest.dto.request;

import com.inventory.common.constants.ChargeGst;
import java.math.BigDecimal;
import lombok.Data;

/**
 * Sets the delivery charge and other charges on an open bill (cart or estimate), with how GST is
 * charged on each. A field left null keeps what the bill has; an amount of 0 removes that charge.
 * A null GST choice on the bill means "as this shop last chose".
 */
@Data
public class UpdateCartChargesRequest {
  private String purchaseId;
  private BigDecimal deliveryCharge;
  private BigDecimal otherCharges;
  private ChargeGst deliveryChargeGst;
  private ChargeGst otherChargesGst;
  /** True to forget the bill's own choice for that charge and go back to the shop's. */
  private Boolean clearDeliveryChargeGst;
  private Boolean clearOtherChargesGst;
}
