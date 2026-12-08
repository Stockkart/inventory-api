package com.inventory.product.rest.dto.response;

import com.inventory.pricing.api.RateLine;
import com.inventory.product.domain.model.enums.DiscountApplicable;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.InventorySellRestriction;
import com.inventory.product.domain.model.enums.ItemType;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.model.enums.SellUnitRule;
import com.inventory.product.domain.model.UnitConversion;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class InventorySummaryDto {
  String id;
  /** Catalog product this lot belongs to (identity source). */
  String productId;
  /** Pricing document ID. Null for legacy inventories without a pricing record. */
  String pricingId;
  String lotId;
  String barcode;
  String name;
  String description;
  String companyName;
  BigDecimal maximumRetailPrice;
  BigDecimal costPrice;
  /** Landed cost per unit after purchase scheme and additional discount. */
  BigDecimal effectiveCostPrice;
  /** This lot's share of its purchase bill's delivery charge, GST included; null = none. */
  BigDecimal deliveryCharge;
  /** Original Price to Retail (PTR). */
  BigDecimal priceToRetail;
  /** Effective selling price (from defaultRate). */
  BigDecimal sellingPrice;
  List<RateLine> rates;
  String defaultRate;
  BigDecimal saleAdditionalDiscount;
  /** Purchase terms, so product search shows and edits them from the row. */
  BigDecimal purchaseAdditionalDiscount;
  SchemeType purchaseSchemeType;
  Integer purchaseSchemePayFor;
  Integer purchaseSchemeFree;
  BigDecimal purchaseSchemePercentage;
  BigDecimal receivedCount;
  Integer receivedBaseCount;
  Integer thresholdCount;
  BigDecimal soldCount;
  Integer soldBaseCount;
  BigDecimal currentCount;
  Integer currentBaseCount;
  /** Physical stock minus quantities reserved in open sale quotations (shop-wide). */
  BigDecimal availableCount;
  Integer availableBaseCount;
  String baseUnit;
  /** Same as baseUnit; GST UQC for invoices / GSTR-1. */
  String uqc;
  UnitConversion unitConversions;
  Integer unitsPerPack;
  String packUnitUqc;
  SellUnitRule sellUnitRule;
  List<AvailableUnitDto> availableUnits;
  String location;
  String shopId;
  String vendorId;
  String vendorPurchaseInvoiceId;
  ItemType itemType;
  Integer itemTypeDegree;
  DiscountApplicable discountApplicable;
  Instant purchaseDate;
  String hsn;
  BillingMode billingMode;
  InventorySellRestriction sellRestriction;
  SchemeType schemeType;
  Integer scheme;
  Integer schemePayFor;
  Integer schemeFree;
  BigDecimal schemePercentage;
  String sgst; // SGST rate (e.g., "9" for 9%)
  String cgst; // CGST rate (e.g., "9" for 9%)
  Instant createdAt;
  /** Vertical extension fields keyed by schema field name (sport, brand, batchNo, …). */
  Map<String, Object> verticalFields;
}

