package com.inventory.shopvoucher.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class VoucherListResponse {
  /** False when the shop's plan does not include vouchers; screens hide them without a refusal. */
  private boolean available;
  /** The caller owns a cafe with table QR ordering: the only one who sees the Vouchers tab. */
  private boolean manageable;
  private List<VoucherResponse> vouchers;
}
