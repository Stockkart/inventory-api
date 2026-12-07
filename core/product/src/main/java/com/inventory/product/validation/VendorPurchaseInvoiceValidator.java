package com.inventory.product.validation;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ChargeGstMode;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.rest.dto.request.PurchaseTaxPreviewRequest;
import com.inventory.product.rest.dto.request.VendorPurchaseInvoiceRequest;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Rejects a supplier bill header that cannot describe a real bill: a negative amount.
 *
 * <p>Used when an invoice is registered and when its header is corrected, so both paths refuse the
 * same things.
 */
@Component
public class VendorPurchaseInvoiceValidator {

  /** The header as it arrives with a stock-in. */
  public void validateHeader(VendorPurchaseInvoiceRequest request) {
    if (request == null) {
      return;
    }
    Set<String> errors = new LinkedHashSet<>();
    rejectIfNegative(errors, "Line subtotal", request.getLineSubTotal());
    rejectIfNegative(errors, "Tax total", request.getTaxTotal());
    rejectIfNegative(errors, "Invoice total", request.getInvoiceTotal());
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
    validateHeaderAmounts(
        request.getShippingCharge(), request.getOtherCharges(), request.getOverallDiscount());
    validateChargeGst(request.getShippingGst(), request.getOtherChargesGst());
  }

  /** The typed header amounts on their own; any of them may be absent. */
  public void validateHeaderAmounts(
      BigDecimal shippingCharge, BigDecimal otherCharges, BigDecimal overallDiscount) {
    Set<String> errors = new LinkedHashSet<>();
    rejectIfNegative(errors, "Shipping charge", shippingCharge);
    rejectIfNegative(errors, "Other charges", otherCharges);
    rejectIfNegative(errors, "Overall discount", overallDiscount);
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  /**
   * A fixed-rate charge needs one of the GST rates; no GST or the items' rates carries none.
   * Absent choices are fine: they mean "as this vendor usually bills".
   */
  public void validateChargeGst(ChargeGst shippingGst, ChargeGst otherChargesGst) {
    Set<String> errors = new LinkedHashSet<>();
    checkChargeGst(errors, "shipping", shippingGst);
    checkChargeGst(errors, "other charges", otherChargesGst);
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  /** Shared with the sale-side charges: the same choice, the same words. */
  static void checkChargeGst(Set<String> errors, String label, ChargeGst gst) {
    if (gst == null) {
      return;
    }
    if (gst.getMode() == null) {
      errors.add("Choose whether GST is charged on " + label);
    } else if (gst.getMode() == ChargeGstMode.FIXED) {
      if (!ChargeGst.isFixedRate(gst.getRatePct())) {
        errors.add("Pick a GST rate for " + label + ": 5, 12, 18, 28 or 40 %");
      }
    } else if (gst.getRatePct() != null) {
      errors.add("A GST rate for " + label + " is only taken with \"At a fixed rate\"");
    }
  }

  private static void rejectIfNegative(Set<String> errors, String label, BigDecimal value) {
    if (value != null && value.signum() < 0) {
      errors.add(label + " cannot be negative");
    }
  }

  /** A preview needs at least one item row; everything else is optional while typing. */
  public void validatePreview(PurchaseTaxPreviewRequest request) {
    if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
      throw new ValidationException("At least one product is needed to preview the bill");
    }
    validateChargeGst(request.getShippingGst(), request.getOtherChargesGst());
  }
}
