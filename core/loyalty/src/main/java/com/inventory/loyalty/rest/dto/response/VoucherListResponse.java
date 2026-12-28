package com.inventory.loyalty.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class VoucherListResponse {
  /** False when the shop's plan does not include vouchers; screens hide them without a refusal. */
  private boolean available;
  private List<VoucherResponse> vouchers;
}
