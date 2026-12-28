package com.inventory.product.domain.model;

import java.math.BigDecimal;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The shop voucher a customer put on an order: its terms as they were then, so an edited order can be
 * worked out again, and what it takes off (GST included).
 */
@Data
@NoArgsConstructor
public class OrderVoucher {
  private String code;
  private boolean percent;
  private BigDecimal value;
  private BigDecimal maxDiscount;
  private BigDecimal minimumBill;
  private BigDecimal discount;
}
