package com.inventory.loyalty.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class LoyaltySettingsResponse {
  private boolean enabled;
  /** False when the shop's plan does not include loyalty. */
  private boolean available;
}
