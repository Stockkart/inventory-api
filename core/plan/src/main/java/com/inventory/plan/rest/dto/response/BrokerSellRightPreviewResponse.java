package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What a sell right's maximum discount means in rupees on one plan, all GST included. Amounts are null and
 * {@code message} says why when the plan has no price.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerSellRightPreviewResponse {

  private String planCode;
  private String planName;
  /** The plan's yearly price. */
  private BigDecimal price;
  private BigDecimal basePrice;
  /** The entered percent of the yearly price, in rupees. */
  private BigDecimal discount;
  private BigDecimal priceAfter;
  /** Highest percent, and its rupees, that keeps the plan at its base price. */
  private BigDecimal maxPercent;
  private BigDecimal maxAmount;
  /** False when the discount would take the plan below its base price (such a right is refused on save). */
  private boolean withinLimit;
  private String message;
}
