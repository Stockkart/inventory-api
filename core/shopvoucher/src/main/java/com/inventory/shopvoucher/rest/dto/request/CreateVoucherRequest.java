package com.inventory.shopvoucher.rest.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Data;

@Data
public class CreateVoucherRequest {
  private String code;
  private Boolean percent;
  private BigDecimal value;
  private BigDecimal maxDiscount;
  private BigDecimal minimumBill;
  private LocalDate startsOn;
  private LocalDate endsOn;
  private Integer totalUses;
  private Integer usesPerCustomer;
  private Boolean showToCustomers;
  private String offerText;
}
