package com.inventory.product.domain.model;

import java.math.BigDecimal;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The shop voucher on a bill: its terms as they were when applied, so the totals can be worked out
 * again on every cart change, and what it takes off now (GST included).
 */
@Data
@NoArgsConstructor
public class BillVoucher {

  public enum Type { PERCENT, FLAT }

  private String code;
  private Type type;
  private BigDecimal value;
  private BigDecimal maxDiscount;
  private BigDecimal minimumBill;
  private BigDecimal discount;
}
