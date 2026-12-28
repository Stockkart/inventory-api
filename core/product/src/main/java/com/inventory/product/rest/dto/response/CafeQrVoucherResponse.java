package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;

/** What a voucher would do to the order the customer has picked. Nothing is counted by asking. */
@Data
@AllArgsConstructor
public class CafeQrVoucherResponse {
  private String code;
  private BigDecimal discount;
  /** What the order would cost with it. */
  private BigDecimal amount;
}
