package com.inventory.analytics.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductSummaryDto {
  private Integer quantitySold;
  private BigDecimal revenue;
  private Integer numberOfBills;
  private Integer uniqueCustomers;
  private Integer repeatCustomers;
  private Integer walkInBills;
  private BigDecimal averagePrice;
}
