package com.inventory.product.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.common.gst.HsnDirectory;
import com.inventory.common.util.HsnCodes;
import com.inventory.pricing.api.PricingClearFields;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.ItemType;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.model.UnitConversion;
import com.inventory.product.rest.dto.request.CreateInventoryRequest;
import com.inventory.product.rest.dto.request.UpdateInventoryRequest;
import com.inventory.product.service.PackagingUnitService;
import com.inventory.product.utils.constants.ProductConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class InventoryValidator {

  /**
   * Auto-generated: {@code LOT-YYYYMMDDHHMMSS-XXXXXXXX}. User-provided: alphanumeric reference.
   */
  private static final Pattern LOT_ID_FORMAT = Pattern.compile(
      "^(LOT-\\d{14}-[A-Z0-9]{8}|[A-Za-z0-9][A-Za-z0-9._/-]{2,63})$");

  private final PackagingUnitService packagingUnitService;
  private final HsnDirectory hsnDirectory;

  public void validateCreateRequest(CreateInventoryRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    if (!StringUtils.hasText(request.getName())) {
      throw new ValidationException("Product name is required");
    }
    if (request.getCount() == null || request.getCount() <= 0) {
      throw new ValidationException("Count must be greater than zero");
    }
    if (request.getSchemeType() == SchemeType.PERCENTAGE) {
      if (request.getSchemePercentage() == null) {
        throw new ValidationException("When schemeType is PERCENTAGE, schemePercentage is required");
      }
      if (request.getSchemePercentage().compareTo(BigDecimal.valueOf(-100)) < 0
          || request.getSchemePercentage().compareTo(BigDecimal.valueOf(100)) > 0) {
        throw new ValidationException("Scheme percentage must be between -100 and 100 (inclusive)");
      }
    } else {
      boolean newStyle = request.getSchemePayFor() != null || request.getSchemeFree() != null;
      if (newStyle) {
        int payFor = request.getSchemePayFor() != null ? request.getSchemePayFor() : 0;
        int free = request.getSchemeFree() != null ? request.getSchemeFree() : 0;
        if (payFor < 0 || free < 0) {
          throw new ValidationException("schemePayFor and schemeFree must be zero or greater (e.g. 10 + 2)");
        }
      } else if (request.getScheme() != null && request.getScheme() < 0) {
        throw new ValidationException("Scheme (free units) must be zero or greater");
      }
    }
    if (request.getItemType() == ItemType.DEGREE
        && (request.getItemTypeDegree() == null || request.getItemTypeDegree() <= 0)) {
      throw new ValidationException("When itemType is DEGREE, itemTypeDegree must be present and greater than zero");
    }
    if (request.getPurchaseDate() != null) {
      validatePurchaseDate(request.getPurchaseDate());
    }
    validateTaxFieldsByBillingMode(request.getBillingMode(), request.getSgst(), request.getCgst());
    validateHsnOnCreate(request.getBillingMode(), request.getHsn());
    validatePackaging(request.getBaseUnit(), request.getUnitsPerPack(), request.getUnitConversions());
  }

  public void validateUpdateRequest(UpdateInventoryRequest request) {
    if (request == null) {
      return;
    }
    if (request.getItemType() == ItemType.DEGREE
        && (request.getItemTypeDegree() == null || request.getItemTypeDegree() <= 0)) {
      throw new ValidationException("When itemType is DEGREE, itemTypeDegree must be present and greater than zero");
    }
    if (request.getSchemeType() == SchemeType.PERCENTAGE) {
      if (request.getSchemePercentage() == null) {
        throw new ValidationException("When schemeType is PERCENTAGE, schemePercentage is required");
      }
      if (request.getSchemePercentage().compareTo(BigDecimal.valueOf(-100)) < 0
          || request.getSchemePercentage().compareTo(BigDecimal.valueOf(100)) > 0) {
        throw new ValidationException("Scheme percentage must be between -100 and 100 (inclusive)");
      }
    } else {
      boolean newStyle = request.getSchemePayFor() != null || request.getSchemeFree() != null;
      if (newStyle) {
        int payFor = request.getSchemePayFor() != null ? request.getSchemePayFor() : 0;
        int free = request.getSchemeFree() != null ? request.getSchemeFree() : 0;
        if (payFor < 0 || free < 0) {
          throw new ValidationException("schemePayFor and schemeFree must be zero or greater");
        }
      } else if (request.getScheme() != null && request.getScheme() < 0) {
        throw new ValidationException("Scheme (free units) must be zero or greater");
      }
    }
    validateClearFields(request);
    validateTaxFieldsOnUpdate(request.getBillingMode(), request.getSgst(), request.getCgst());
    validateHsnOnUpdate(request);
    if (request.getBaseUnit() != null || request.getUnitConversions() != null) {
      Integer unitsPerPack = request.getUnitConversions() != null
          ? request.getUnitConversions().getFactor()
          : null;
      validatePackaging(request.getBaseUnit(), unitsPerPack, request.getUnitConversions());
    }
  }

  private void validatePackaging(
      String baseUnit,
      Integer unitsPerPack,
      UnitConversion unitConversions) {
    String effectiveBase = StringUtils.hasText(baseUnit)
        ? PackagingUnitService.normalizeUqc(baseUnit)
        : "UNT";
    packagingUnitService.validateBaseUnit(effectiveBase);

    Integer effectiveUnitsPerPack = unitsPerPack;
    if ((effectiveUnitsPerPack == null || effectiveUnitsPerPack <= 0)
        && unitConversions != null
        && unitConversions.getFactor() != null
        && unitConversions.getFactor() > 0) {
      effectiveUnitsPerPack = unitConversions.getFactor();
    }
    packagingUnitService.validateUnitsPerPack(effectiveBase, effectiveUnitsPerPack);

    if (unitConversions != null && StringUtils.hasText(unitConversions.getUnit())) {
      String packUnit = unitConversions.getUnit().trim().toUpperCase();
      if (packUnit.equals(effectiveBase)) {
        throw new ValidationException("Pack unit cannot be the same as base UQC");
      }
      if (unitConversions.getFactor() == null || unitConversions.getFactor() <= 0) {
        throw new ValidationException("unitConversions.factor must be greater than zero");
      }
    }
  }

  static final String GST_REQUIRED =
      "SGST and CGST are required (enter 0 for a GST-exempt item)";

  static final String HSN_REQUIRED = "HSN code is required for a GST item";

  static final String HSN_INVALID = "HSN code must be 4, 6 or 8 digits";

  static final String HSN_NOT_IN_GST_LIST = "HSN code %s is not in the GST HSN list";

  static final String PURCHASE_DATE_NOT_EDITABLE = "Purchase date cannot be edited";

  /**
   * GST belongs to the lot; the shop has no rate to fall back on. A taxable (non-BASIC) lot must
   * state both SGST and CGST on create, 0 for an exempt item. A BASIC (estimate-only) lot carries
   * none.
   */
  private void validateTaxFieldsByBillingMode(BillingMode billingMode, String sgst, String cgst) {
    BillingMode effectiveMode = billingMode != null ? billingMode : BillingMode.REGULAR;
    if (effectiveMode != BillingMode.BASIC) {
      if (!StringUtils.hasText(sgst) || !StringUtils.hasText(cgst)) {
        throw new ValidationException(GST_REQUIRED);
      }
      return;
    }
    if (StringUtils.hasText(sgst) || StringUtils.hasText(cgst)) {
      throw new ValidationException("SGST/CGST must not be provided when billingMode is BASIC");
    }
  }

  /**
   * Every line of a GST sale is filed under its item's HSN, and a blank or malformed code makes the
   * GSTR-1 fail on the portal. So a taxable (non-BASIC) lot must state a valid code; a BASIC lot
   * need not, but a code it does state must be valid. Valid means the right shape and an entry of
   * the GST HSN list: the portal also rejects a well-formed code that is not a tariff line
   * (RET191349, as Kuber's {@code 30049009} was).
   */
  private void validateHsnOnCreate(BillingMode billingMode, String hsn) {
    if (!StringUtils.hasText(hsn)) {
      if (billingMode != BillingMode.BASIC) {
        throw new ValidationException(HSN_REQUIRED);
      }
      return;
    }
    validateHsnCode(hsn);
  }

  /** A code an update sends must be valid; whether it may be blank depends on the lot (below). */
  private void validateHsnOnUpdate(UpdateInventoryRequest request) {
    if (StringUtils.hasText(request.getHsn())) {
      validateHsnCode(request.getHsn());
    }
  }

  /** The shape first, so a malformed code keeps its own message; then the GST HSN list. */
  private void validateHsnCode(String hsn) {
    if (!HsnCodes.isValid(hsn)) {
      throw new ValidationException(HSN_INVALID);
    }
    if (!hsnDirectory.isKnown(hsn)) {
      throw new ValidationException(String.format(HSN_NOT_IN_GST_LIST, hsn));
    }
  }

  /**
   * An update leaves the HSN alone unless it sends or clears it. Like GST, it may not blank the
   * code of a lot that is taxable after the update ({@code storedMode} unless the request changes
   * it). Lots saved before this check keep whatever they have until edited.
   */
  public void validateHsnKept(UpdateInventoryRequest request, BillingMode storedMode) {
    BillingMode mode = request.getBillingMode() != null ? request.getBillingMode() : storedMode;
    if (mode == BillingMode.BASIC) {
      return;
    }
    boolean clearing = request.getClearFields() != null && request.getClearFields().contains("hsn");
    boolean blanking = request.getHsn() != null && !StringUtils.hasText(request.getHsn());
    if (clearing || blanking) {
      throw new ValidationException(HSN_REQUIRED);
    }
  }

  /**
   * An update leaves GST alone unless it sends it; what it sends must not blank a taxable lot's
   * rate (BASIC lots carry none).
   */
  private void validateTaxFieldsOnUpdate(BillingMode billingMode, String sgst, String cgst) {
    if (billingMode == BillingMode.BASIC) {
      validateTaxFieldsByBillingMode(billingMode, sgst, cgst);
      return;
    }
    if ((sgst != null && !StringUtils.hasText(sgst)) || (cgst != null && !StringUtils.hasText(cgst))) {
      throw new ValidationException(GST_REQUIRED);
    }
  }

  /**
   * A lot's purchase date is set at stock-in and cannot be edited. An update may resend the
   * stored day (same UTC day), which changes nothing; any other day is rejected.
   */
  public void validatePurchaseDateUnchanged(Instant requested, Instant stored) {
    if (requested == null) {
      return;
    }
    if (stored == null
        || !requested.truncatedTo(ChronoUnit.DAYS).equals(stored.truncatedTo(ChronoUnit.DAYS))) {
      throw new ValidationException(PURCHASE_DATE_NOT_EDITABLE);
    }
  }

  /**
   * Purchase date must be within 30 days in the past and not more than 30 days in the future.
   */
  /** Names in clearFields must be clearable, and not sent with a value for the same field. */
  private void validateClearFields(UpdateInventoryRequest request) {
    if (request.getClearFields() == null) {
      return;
    }
    for (String field : request.getClearFields()) {
      if (!ProductConstants.CLEARABLE_INVENTORY_FIELDS.contains(field)
          && !PricingClearFields.ALL.contains(field)) {
        throw new ValidationException("Field cannot be cleared: " + field);
      }
      if (valueSentFor(field, request)) {
        throw new ValidationException("Field is both set and cleared: " + field);
      }
    }
  }

  private static boolean valueSentFor(String field, UpdateInventoryRequest r) {
    return switch (field) {
      case "barcode" -> r.getBarcode() != null;
      case "description" -> r.getDescription() != null;
      case "companyName" -> r.getCompanyName() != null;
      case "location" -> r.getLocation() != null;
      case "hsn" -> r.getHsn() != null;
      case "discountApplicable" -> r.getDiscountApplicable() != null;
      case "thresholdCount" -> r.getThresholdCount() != null;
      case PricingClearFields.SALE_ADDITIONAL_DISCOUNT -> r.getSaleAdditionalDiscount() != null;
      case PricingClearFields.PURCHASE_ADDITIONAL_DISCOUNT -> r.getPurchaseAdditionalDiscount() != null;
      case PricingClearFields.SALE_SCHEME -> r.getSchemePayFor() != null
          || r.getSchemeFree() != null || r.getSchemePercentage() != null || r.getScheme() != null;
      case PricingClearFields.PURCHASE_SCHEME -> r.getPurchaseSchemePayFor() != null
          || r.getPurchaseSchemeFree() != null || r.getPurchaseSchemePercentage() != null;
      default -> false;
    };
  }

  private void validatePurchaseDate(Instant purchaseDate) {
    Instant now = Instant.now();
    Instant minAllowed = now.minus(30, ChronoUnit.DAYS);
    Instant maxAllowed = now.plus(30, ChronoUnit.DAYS);
    if (purchaseDate.isBefore(minAllowed)) {
      throw new ValidationException("Purchase date cannot be more than 30 days in the past");
    }
    if (purchaseDate.isAfter(maxAllowed)) {
      throw new ValidationException("Purchase date cannot be more than 30 days in the future");
    }
  }

  public void validateShopId(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      throw new ValidationException("Shop ID is required");
    }
  }

  public void validateLotId(String lotId) {
    if (!StringUtils.hasText(lotId)) {
      throw new ValidationException("Lot ID is required");
    }
    if (lotId.trim().length() > 128) {
      throw new ValidationException("Lot ID is too long");
    }
  }

  public void validateLotIdFormat(String lotId) {
    if (!StringUtils.hasText(lotId)) {
      throw new ValidationException("Lot ID is required");
    }
    String trimmed = lotId.trim();
    if (trimmed.length() > 64) {
      throw new ValidationException("Lot ID must be at most 64 characters");
    }
    if (!LOT_ID_FORMAT.matcher(trimmed).matches()) {
      throw new ValidationException(
          "Lot ID must be LOT-YYYYMMDDHHMMSS-XXXXXXXX or an alphanumeric reference (letters, numbers, ., _, /, -)");
    }
  }
}
