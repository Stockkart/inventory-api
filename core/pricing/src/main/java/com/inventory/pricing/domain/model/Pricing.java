package com.inventory.pricing.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Pricing data for an inventory item.
 * One-to-one with inventory: each inventory has exactly one pricing record.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "pricing")
public class Pricing {

  @Id
  private String id;

  private String shopId;

  /** Maximum Retail Price (MRP) */
  private BigDecimal maximumRetailPrice;

  /** Cost Price (CP) as entered on the vendor invoice, before scheme and additional discount. */
  private BigDecimal costPrice;

  /**
   * Landed cost per unit before GST: costPrice after purchaseScheme and purchaseAdditionalDiscount,
   * with the GST taken out when {@link #costPriceIncludesTax} is set. Derived on save; this is the
   * figure margin must be measured against.
   */
  private BigDecimal effectiveCostPrice;

  /**
   * True when costPrice was entered off a bill whose rates include GST. Null or false means
   * costPrice is before GST, which is how every record written before this field existed reads.
   */
  private Boolean costPriceIncludesTax;

  /** Price to Retail (PTR). Immutable after creation. Base price when defaultRate is "priceToRetail". */
  private BigDecimal priceToRetail;

  /** Named rates (e.g., Rate-A=100, Rate-B=80). Optional. */
  private List<Rate> rates;

  /**
   * Default price source. One of: "maximumRetailPrice", "priceToRetail", "costPrice", or a rate name from rates.
   * When not provided at creation, defaults to "priceToRetail".
   */
  private String defaultRate;

  /** Selling price (effective price for sales). Updated when defaultRate changes. Can be set directly. */
  private BigDecimal sellingPrice;

  /** Additional discount percentage (-100 to 100; negative = markup) - sale default */
  private BigDecimal saleAdditionalDiscount;

  /** Purchase add. discount % from vendor. Feeds effectiveCostPrice. */
  private BigDecimal purchaseAdditionalDiscount;

  /** Purchase scheme/deal from vendor. Feeds effectiveCostPrice. */
  private Scheme purchaseScheme;

  /** Sale scheme/deal (e.g. 7+1). FIXED_UNITS or PERCENTAGE. */
  private Scheme saleScheme;

  /** State GST rate (e.g., "9" for 9%) */
  private String sgst;

  /** Central GST rate (e.g., "9" for 9%) */
  private String cgst;

  /**
   * This lot's equal share of its purchase bill's delivery charge, GST included. Null when the
   * bill had none, or was recorded before the field existed. Stored only; no price reads it.
   */
  private BigDecimal deliveryCharge;

  private Instant createdAt;
  private Instant updatedAt;
}
