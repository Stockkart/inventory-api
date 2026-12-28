package com.inventory.shopvoucher.rest.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class VoucherResponse {
  private String code;
  private boolean percent;
  private BigDecimal value;
  private BigDecimal maxDiscount;
  private BigDecimal minimumBill;
  private LocalDate startsOn;
  private LocalDate endsOn;
  private Integer usesLeft;
  private int usedCount;
  private Integer usesPerCustomer;
  private boolean active;
  private boolean showToCustomers;
  private String offerText;
  /** Whether a bill could use it today. */
  private boolean running;
}
