package com.inventory.analytics.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/** One buyer of the picked product. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductBuyerDto {
  private String customerId;
  private String customerName;
  private Integer timesBought;
  private Integer quantity;
  private BigDecimal amountSpent;
  private Instant lastBoughtAt;
}
