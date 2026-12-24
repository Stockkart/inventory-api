package com.inventory.pluginengine.cart;

import java.math.BigDecimal;
import java.util.List;
import lombok.Builder;
import lombok.Data;

/** Vertical-neutral cart line output — mapped to purchase line items in core product. */
@Data
@Builder
public class CartLineSnapshot {

  private String sellableRef;
  private String stockRef;
  private CartSellMode sellMode;

  private String name;
  private String billingMode;
  private BigDecimal quantity;
  private String saleUnit;
  private String baseUnit;
  private String packUnitUqc;
  private Integer baseQuantity;
  private Integer unitFactor;

  /** Kitchen station, resolved and frozen when the line was added (cafe only). */
  private String department;

  /** Preparation instruction for the kitchen, e.g. "no onion" (cafe only). Blank becomes null. */
  private String note;

  /** Extras chosen on a menu line, in group-then-option order; null when none (cafe only). */
  private List<CartExtra> extras;

  /** Whether the price already contains GST, frozen on the line. Null = decided by the MRP rule. */
  private Boolean priceIncludesGst;

  private BigDecimal maximumRetailPrice;
  private BigDecimal priceToRetail;
  private BigDecimal discount;
  private BigDecimal saleAdditionalDiscount;
  private BigDecimal totalAmount;
  private String sgst;
  private String cgst;
  private BigDecimal costPrice;
  private BigDecimal costTotal;

  private String schemeType;
  private Integer schemePayFor;
  private Integer schemeFree;
  private BigDecimal schemePercentage;
}
