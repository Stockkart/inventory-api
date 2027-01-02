package com.inventory.product.rest.dto.response;

import com.inventory.product.domain.model.CafeTableOrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.Data;

@Data
public class CafeQrOrderResponse {
  private String id;
  private int orderNo;
  private String tableName;
  /** A Shop QR guest's token (cafe Shop QR); null at a table. */
  private String tokenNo;
  private CafeTableOrderStatus status;
  private List<Line> lines;
  /** The voucher on this order and what it takes off, already out of {@code amount}; null without one. */
  private String voucherCode;
  private BigDecimal voucherDiscount;
  /** All three derived on read by the shared bill calculation; paise included; the bill rounds once at settlement. */
  private BigDecimal amount;
  private BigDecimal paid;
  private BigDecimal balance;
  /** What the guest pays for this order, whole rupees; never below zero. */
  private BigDecimal payAmount;
  /** The guest said they paid but the stock went first: the cashier refunds. */
  private boolean soldOut;
  private Instant createdAt;
  /** Only on a response that opened a new session; the phone keeps it and sends it as a header. */
  private String groupSecret;

  @Data
  public static class Line {
    private String name;
    private int quantity;
    private BigDecimal unitPrice;
    /** Server-computed line amount as the bill prices it. */
    private BigDecimal lineTotal;
    private String note;
    /** Chosen extras, in group-then-option order; null when none. Their price is inside unitPrice. */
    private List<Extra> extras;
  }

  @Data
  public static class Extra {
    private String name;
    private BigDecimal price;
  }
  /** The cafe has handed the food over. */
  private boolean delivered;
}
