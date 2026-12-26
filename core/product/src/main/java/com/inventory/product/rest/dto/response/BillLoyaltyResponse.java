package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class BillLoyaltyResponse {
  /** MATCHED, EMAIL_MISMATCH, NOT_MEMBER or OFF. */
  private String status;
  /** Points the member has now; only when matched. */
  private Integer balance;
}
