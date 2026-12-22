package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Change to hand back. Display only: completing the sale computes it again. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CashChangeResponse {
  private BigDecimal changeReturned;
}
