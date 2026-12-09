package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Live figures for a broker's voucher before it is created; {@code message} is null when it can be created. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerVoucherPreviewResponse {

  private String planCode;
  private String planName;
  private BigDecimal price;
  private BigDecimal discount;
  private BigDecimal priceAfter;
  /** Most the broker may give on this plan, as a percent of the list price, and in rupees. */
  private BigDecimal maxDiscountPercent;
  private BigDecimal maxDiscountAmount;
  private boolean withinRights;
  private String message;
}
