package com.inventory.loyalty.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class LoyaltySettingsResponse {
  private boolean enabled;
  /** False when the shop's plan does not include loyalty. */
  private boolean available;
  private Integer earnPoints;
  private BigDecimal earnPerAmount;
  private BigDecimal earnMinimumBill;
  private Integer pointsExpiryDays;
  private Integer maxEarningBillsPerDay;
}
