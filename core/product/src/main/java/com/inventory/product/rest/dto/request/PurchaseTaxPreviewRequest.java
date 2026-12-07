package com.inventory.product.rest.dto.request;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/**
 * The stock-in screen as it stands, before it is submitted: the same item rows
 * {@code POST /inventory/bulk} takes, the vendor, how the bill states tax, and whatever header
 * charges have been typed so far (all optional).
 */
@Data
public class PurchaseTaxPreviewRequest {
  private String vendorId;
  private PurchaseTaxTreatment taxTreatment;
  private List<CreateInventoryItemRequest> items;

  /** Typed header charges. The subtotal, tax and invoice total are worked out from the items. */
  private BigDecimal shippingCharge;
  private BigDecimal otherCharges;
  /**
   * How GST was charged on the shipping charge and on the other charges. Omitted means "as this
   * vendor usually bills", and no GST when nothing is remembered.
   */
  private ChargeGst shippingGst;
  private ChargeGst otherChargesGst;
  private BigDecimal overallDiscount;
  private BigDecimal roundOff;
}
