package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/** One refunded line for list/history views */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RefundSummaryItemDto {

  private String inventoryId;

  /** Set instead of {@code inventoryId} for a cooked dish sold without a stock lot. */
  private String sellableRef;

  /** The sold line's own ref when it had one, so two lines of one dish stay apart. */
  private String lineRef;

  private String name;

  /** Names of the extras the dish was sold with, in order; null when none. */
  private List<String> extras;

  private Integer quantity;

  private BigDecimal priceToRetail;

  private BigDecimal itemRefundAmount;

  // --- The line as it was billed, so a note reads like the invoice it credits ---
  /** MRP printed on the original invoice line. */
  private BigDecimal maximumRetailPrice;
  /** Additional discount percentage applied on the sale. */
  private BigDecimal saleAdditionalDiscount;
  /** GST rates as charged, e.g. "2.5" each. */
  private String sgst;
  private String cgst;
  /** The two rates together, e.g. 5 for 2.5 + 2.5; worked out here so every screen reads one figure. */
  private BigDecimal gstRatePct;
  /** Sale scheme as billed: FIXED_UNITS with payFor/free, or PERCENTAGE. */
  private String schemeType;
  private Integer schemePayFor;
  private Integer schemeFree;
  private BigDecimal schemePercentage;
  /** Value the credited tax is charged on, and the tax itself. */
  private BigDecimal taxableValue;
  private BigDecimal cgstAmount;
  private BigDecimal sgstAmount;
  /** IGST reversed on this line, when the sale was interstate. */
  private BigDecimal igstAmount;
}
