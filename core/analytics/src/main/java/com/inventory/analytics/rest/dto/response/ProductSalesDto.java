package com.inventory.analytics.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** One product (or the rolled-up "Other" slice) in the product sales ranking and pie. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductSalesDto {
  private String productId;
  private String name;
  private Integer quantitySold;
  private BigDecimal revenue;
  private Integer numberOfSales;
}
