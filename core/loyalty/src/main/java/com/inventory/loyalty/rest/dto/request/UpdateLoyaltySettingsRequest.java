package com.inventory.loyalty.rest.dto.request;

import java.math.BigDecimal;
import lombok.Data;

@Data
public class UpdateLoyaltySettingsRequest {
  private Boolean enabled;
  /** The rules; a field left out stays as it was. */
  private Integer earnPoints;
  private BigDecimal earnPerAmount;
  private BigDecimal earnMinimumBill;
  /** 0 means never. */
  private Integer pointsExpiryDays;
  private Integer maxEarningBillsPerDay;
}
