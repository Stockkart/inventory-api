package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import lombok.Data;

@Data
public class BillVoucherResponse {
  private String code;
  /** GST-inclusive rupees it takes off now; zero when the bill is below its minimum. */
  private BigDecimal discount;
}
