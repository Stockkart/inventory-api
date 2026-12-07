package com.inventory.product.service;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.DocumentTypes;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.Shop;
import org.springframework.util.StringUtils;

/**
 * Which GST choice applies to a sale's delivery charge and other charges, and where it came from:
 * the bill's own choice, else the shop's remembered one, else the default for a shop with a
 * GSTIN (at the items' rates: a seller's delivery or packing charge is part of the supply and
 * taxed with the goods). A shop with no GSTIN charges no GST on anything, so neither choice
 * applies there and the bill says so to the screen through {@link #taxApplicable}.
 */
public final class SaleChargeChoices {

  public enum Source { STATED, SHOP, DEFAULT }

  public record Resolved(ChargeGst delivery, Source deliverySource, ChargeGst other,
      Source otherSource, boolean taxApplicable) {}

  private SaleChargeChoices() {}

  /**
   * @param billingModeTaxable whether the bill's billing mode carries GST at all (REGULAR, not
   *     BASIC); {@code shop} may be null when it could not be read, which reads as no GSTIN
   */
  public static Resolved resolve(Purchase bill, Shop shop, boolean billingModeTaxable) {
    // An estimate is simple: its charges are added to the total, no GST, no choice to make, and
    // the shop's memory of how it bills its tax invoices does not reach it.
    if (DocumentTypes.isEstimate(bill)) {
      return new Resolved(ChargeGst.none(), Source.DEFAULT, ChargeGst.none(), Source.DEFAULT, false);
    }
    boolean taxable = billingModeTaxable && shop != null && StringUtils.hasText(shop.getGstinNo());
    ChargeGst shopDelivery = shop == null ? null : shop.getDefaultSaleDeliveryChargeGst();
    ChargeGst shopOther = shop == null ? null : shop.getDefaultSaleOtherChargesGst();
    return new Resolved(
        pick(bill.getDeliveryChargeGst(), shopDelivery),
        source(bill.getDeliveryChargeGst(), shopDelivery),
        pick(bill.getOtherChargesGst(), shopOther),
        source(bill.getOtherChargesGst(), shopOther),
        taxable);
  }

  private static ChargeGst pick(ChargeGst stated, ChargeGst remembered) {
    if (stated != null) {
      return stated;
    }
    return remembered != null ? remembered : ChargeGst.itemRates();
  }

  private static Source source(ChargeGst stated, ChargeGst remembered) {
    if (stated != null) {
      return Source.STATED;
    }
    return remembered != null ? Source.SHOP : Source.DEFAULT;
  }
}
