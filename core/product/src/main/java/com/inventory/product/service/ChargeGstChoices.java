package com.inventory.product.service;

import com.inventory.common.constants.ChargeGst;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Whether a bill's shipping and other charges carry GST: what the bill says, else what this vendor
 * did last time, else none.
 *
 * <p>The preview and stock-in both ask here, so the screen shows the figures that are stored.
 * Stock-in keeps an explicit choice on the vendor for next time.
 */
@Component
@RequiredArgsConstructor
public class ChargeGstChoices {

  /** Where an applied choice came from. */
  public enum Source { STATED, VENDOR, NONE }

  /** The choice for each charge, and where it came from. Never null. */
  public record Resolved(ChargeGst shipping, Source shippingSource, ChargeGst other,
      Source otherSource) {}

  private final PurchaseTaxTreatmentResolver vendorHabits;

  public Resolved resolve(ChargeGst shipping, ChargeGst other, String vendorId) {
    PurchaseTaxTreatmentResolver.UsualChargeGst usual = shipping != null && other != null
        ? new PurchaseTaxTreatmentResolver.UsualChargeGst(null, null)
        : vendorHabits.usualChargeGst(vendorId);
    return new Resolved(
        pick(shipping, usual.shipping()), source(shipping, usual.shipping()),
        pick(other, usual.other()), source(other, usual.other()));
  }

  private static ChargeGst pick(ChargeGst stated, ChargeGst usual) {
    if (stated != null) {
      return stated;
    }
    return usual != null ? usual : ChargeGst.none();
  }

  private static Source source(ChargeGst stated, ChargeGst usual) {
    if (stated != null) {
      return Source.STATED;
    }
    return usual != null ? Source.VENDOR : Source.NONE;
  }
}
