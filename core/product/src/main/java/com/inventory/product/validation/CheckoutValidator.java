package com.inventory.product.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.utils.CheckoutUtils;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CheckoutRequest;
import com.inventory.product.rest.dto.request.UpdateCartChargesRequest;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.utils.constants.ProductConstants;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class CheckoutValidator {

  public void validateCheckoutItem(CheckoutRequest.CheckoutItem item) {
    if (!StringUtils.hasText(item.getId())) {
      throw new ValidationException("ID is required for item");
    }
    if (item.getQuantity() == null || item.getQuantity() <= 0) {
      throw new ValidationException("Invalid quantity for item: " + item.getId());
    }
    if (item.getQuantity() > ProductConstants.MAX_QUANTITY_PER_ITEM) {
      throw new ValidationException("Maximum quantity per item is " + ProductConstants.MAX_QUANTITY_PER_ITEM);
    }
    if (item.getPriceToRetail() == null || item.getPriceToRetail().compareTo(BigDecimal.ZERO) <= 0) {
      throw new ValidationException("Selling price must be greater than zero for item: " + item.getId());
    }
  }

  public void validateShopIdAndUserId(String shopId, String userId) {
    if (shopId == null || userId == null) {
      throw new ValidationException("Shop ID and User ID are required. Please ensure you are authenticated.");
    }
  }

  public void validateAddToCartRequest(AddToCartRequest request) {
    if (request == null) {
      throw new ValidationException("Add to cart request cannot be null");
    }
    if (!StringUtils.hasText(request.getBusinessType())) {
      throw new ValidationException("Business type is required");
    }
    if (request.getItems() == null) {
      throw new ValidationException("Cart items are required");
    }
    if (request.getItems().size() > ProductConstants.MAX_ITEMS_PER_SALE) {
      throw new ValidationException("Exceeded maximum number of items per sale (" + ProductConstants.MAX_ITEMS_PER_SALE + ")");
    }
  }

  public void validateCartItem(AddToCartRequest.CartItem item) {
    if (!StringUtils.hasText(item.getId())) {
      throw new ValidationException("ID is required for item");
    }
    if (StringUtils.hasText(item.getUnit()) && !item.getUnit().trim().toUpperCase().matches("^[A-Z0-9_ ]+$")) {
      throw new ValidationException("Invalid unit for item: " + item.getId());
    }
    // Quantity may be null or 0 when only updating saleAdditionalDiscount, scheme, or priceToRetail (item must already be in cart)
    boolean hasSchemeChange = item.getSchemePayFor() != null || item.getSchemeFree() != null
        || item.getSchemeType() != null || item.getSchemePercentage() != null;
    boolean hasBaseQuantity = item.getBaseQuantity() != null && item.getBaseQuantity() != 0;
    boolean hasQuantity = item.getQuantity() != null && item.getQuantity() != 0;
    boolean updateOnly = (item.getQuantity() == null || item.getQuantity() == 0)
        && !hasBaseQuantity
        && (item.getSaleAdditionalDiscount() != null || hasSchemeChange || item.getPriceToRetail() != null
            || StringUtils.hasText(item.getRateName()));
    // A rate is picked on a line, or on units being added; a "−" only takes units off.
    if (StringUtils.hasText(item.getRateName())
        && ((item.getQuantity() != null && item.getQuantity() < 0)
            || (item.getBaseQuantity() != null && item.getBaseQuantity() < 0))) {
      throw new ValidationException("rateName cannot be sent with a quantity decrease for item: " + item.getId());
    }
    if (!updateOnly) {
      if (!hasQuantity && !hasBaseQuantity) {
        throw new ValidationException("Quantity or baseQuantity is required for item: " + item.getId());
      }
      if (item.getQuantity() != null && Math.abs(item.getQuantity()) > ProductConstants.MAX_QUANTITY_PER_ITEM) {
        throw new ValidationException("Maximum quantity per item is " + ProductConstants.MAX_QUANTITY_PER_ITEM);
      }
      if (item.getBaseQuantity() != null && item.getBaseQuantity() == 0) {
        throw new ValidationException("baseQuantity cannot be zero for item: " + item.getId());
      }
      if (hasQuantity && hasBaseQuantity) {
        int quantitySign = Integer.signum(item.getQuantity());
        int baseQuantitySign = Integer.signum(item.getBaseQuantity());
        if (quantitySign != baseQuantitySign) {
          throw new ValidationException("quantity and baseQuantity must have same direction for item: " + item.getId());
        }
      }
    }
    // Selling price is optional. When omitted for positive quantity, backend uses inventory default price
    // for the selected sale unit. When provided, it must be > 0.
    if (item.getPriceToRetail() != null && item.getPriceToRetail().compareTo(BigDecimal.ZERO) <= 0) {
      throw new ValidationException("Selling price must be greater than zero for item: " + item.getId());
    }
    // saleAdditionalDiscount is optional; when provided must be -100 to 100.
    // Negative values act as markup (e.g. -2% increases sell price by 2%).
    if (item.getSaleAdditionalDiscount() != null) {
      if (item.getSaleAdditionalDiscount().compareTo(BigDecimal.valueOf(-100)) < 0
          || item.getSaleAdditionalDiscount().compareTo(BigDecimal.valueOf(100)) > 0) {
        throw new ValidationException("Sale add. discount for item " + item.getId() + " must be between -100 and 100 (negative = markup)");
      }
    }
    // Scheme validation:
    // - When schemeType is PERCENTAGE, schemePercentage must be between -100 and 100 (inclusive).
    // - Otherwise, when schemePayFor / schemeFree are provided, they must be valid.
    if (item.getSchemeType() == SchemeType.PERCENTAGE) {
      if (item.getSchemePercentage() == null) {
        throw new ValidationException("Scheme percentage is required when schemeType is PERCENTAGE for item: " + item.getId());
      }
      if (item.getSchemePercentage().compareTo(BigDecimal.valueOf(-100)) < 0
          || item.getSchemePercentage().compareTo(BigDecimal.valueOf(100)) > 0) {
        throw new ValidationException("Scheme percentage for item " + item.getId() + " must be between -100 and 100 (inclusive)");
      }
    } else {
      // Scheme: when provided, schemePayFor must be > 0 and schemeFree must be >= 0 (e.g. "2 free on 10" = payFor 10, free 2)
      if (item.getSchemePayFor() != null && item.getSchemePayFor() <= 0) {
        throw new ValidationException("Scheme pay-for for item " + item.getId() + " must be greater than zero");
      }
      if (item.getSchemeFree() != null && item.getSchemeFree() < 0) {
        throw new ValidationException("Scheme free units for item " + item.getId() + " must be zero or greater");
      }
    }
  }

  /**
   * Charges on an open bill: amounts not negative, to the paisa and within reason; a GST choice,
   * when given, valid as on a vendor bill. Absent fields are left as they are on the bill.
   */
  public void validateUpdateChargesRequest(UpdateCartChargesRequest request) {
    if (request == null) {
      throw new ValidationException("Update charges request cannot be null");
    }
    if (!StringUtils.hasText(request.getPurchaseId())) {
      throw new ValidationException("Purchase ID is required");
    }
    Set<String> errors = new java.util.LinkedHashSet<>();
    checkChargeAmount(errors, "Delivery charge", request.getDeliveryCharge());
    checkChargeAmount(errors, "Other charges", request.getOtherCharges());
    VendorPurchaseInvoiceValidator.checkChargeGst(errors, "delivery", request.getDeliveryChargeGst());
    VendorPurchaseInvoiceValidator.checkChargeGst(errors, "other charges", request.getOtherChargesGst());
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  static final BigDecimal MAX_CHARGE = new BigDecimal("999999");

  private static void checkChargeAmount(Set<String> errors, String label, BigDecimal value) {
    if (value == null) {
      return;
    }
    if (value.signum() < 0) {
      errors.add(label + " cannot be negative");
    } else if (value.compareTo(MAX_CHARGE) > 0) {
      errors.add(label + " is too large");
    } else if (value.stripTrailingZeros().scale() > 2) {
      errors.add(label + " can have at most 2 decimals");
    }
  }

  public void validateUpdateStatusRequest(UpdatePurchaseStatusRequest request) {
    if (request == null) {
      throw new ValidationException("Update purchase status request cannot be null");
    }
    if (request.getPurchaseId() == null || !StringUtils.hasText(request.getPurchaseId())) {
      throw new ValidationException("Purchase ID is required");
    }
    if (request.getStatus() == null) {
      throw new ValidationException("Status is required");
    }
  }

  public void validateStatusTransition(PurchaseStatus currentStatus, PurchaseStatus requestedStatus) {
    // COMPLETED -> any status, COMPLETED included: a second completion would take stock,
    // count the bill and post the accounts again.
    if (currentStatus == PurchaseStatus.COMPLETED) {
      throw new ValidationException("Cannot change status from COMPLETED. Purchase is already completed.");
    }

    // If status is not changing, allow it
    if (currentStatus == requestedStatus) {
      return;
    }

    // CREATED -> PENDING:
    if (currentStatus == PurchaseStatus.CREATED && requestedStatus == PurchaseStatus.PENDING) {
      return;
    }

    // CREATED -> CANCELLED: manual quotation cancel
    if (currentStatus == PurchaseStatus.CREATED && requestedStatus == PurchaseStatus.CANCELLED) {
      return;
    }

    // PENDING or CREATED / COMPLETED: Allowed
    if (currentStatus == PurchaseStatus.PENDING) {
      if (requestedStatus == PurchaseStatus.CREATED || requestedStatus == PurchaseStatus.COMPLETED) {
        return;
      }
    }

    // Any other transition: Not allowed
    throw new ValidationException(
        String.format("Invalid status transition from %s to %s. " +
                "Allowed transitions: CREATED->PENDING, PENDING->CREATED, PENDING->COMPLETED",
            currentStatus, requestedStatus));
  }

  /**
   * Resolve and validate that all cart items use a consistent billing mode. Cannot mix REGULAR and BASIC.
   */
  public BillingMode resolveAndValidateCartBillingMode(Purchase existingCart, List<PurchaseItem> newItems) {
    Set<BillingMode> observed = new HashSet<>();
    BillingMode existingCartMode = existingCart != null ? existingCart.getBillingMode() : null;
    List<PurchaseItem> existingItems = existingCart != null && existingCart.getItems() != null
        ? existingCart.getItems()
        : List.of();
    boolean hasExistingItems = !existingItems.isEmpty();
    if (hasExistingItems) {
      observed.add(CheckoutUtils.normalizeBillingMode(existingCartMode));
      for (PurchaseItem item : existingItems) {
        observed.add(CheckoutUtils.normalizeBillingMode(item.getBillingMode()));
      }
    }
    if (newItems != null) {
      for (PurchaseItem item : newItems) {
        observed.add(CheckoutUtils.normalizeBillingMode(item.getBillingMode()));
      }
    }
    if (observed.size() > 1) {
      throw new ValidationException("Cannot mix REGULAR and BASIC inventory items in a single cart");
    }
    if (observed.isEmpty()) {
      return BillingMode.REGULAR;
    }
    return observed.iterator().next();
  }
}
