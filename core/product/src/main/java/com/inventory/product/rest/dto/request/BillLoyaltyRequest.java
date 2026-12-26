package com.inventory.product.rest.dto.request;

import lombok.Data;

@Data
public class BillLoyaltyRequest {
  /** The email the customer gave at the counter. */
  private String email;
}
