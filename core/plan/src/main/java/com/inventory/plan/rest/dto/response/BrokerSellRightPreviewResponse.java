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
  /** The most a voucher may take off this plan (price minus base price): what 100% means. */
  private BigDecimal maxAmount;
  /** The entered percent of that room, in rupees. */
  private BigDecimal discount;
  private BigDecimal priceAfter;
  private String message;
}
