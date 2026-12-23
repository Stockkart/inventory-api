package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/**
 * Request DTO for processing refunds.
 * Supports partial refunds by specifying items and quantities to refund.
 */
@Data
public class RefundRequest {
  /**
   * Purchase ID to verify which purchase the refund belongs to.
   */
  private String purchaseId;

  /**
   * List of items to refund with quantities.
   * Partial refunds are supported - only specify items and quantities to refund.
   */
  private List<RefundItem> items;

  /**
   * Optional reason or notes for the refund.
   */
  private String reason;

  /**
   * How the customer is refunded: {@code CASH}, {@code ONLINE}, {@code CREDIT}, or mixed methods.
   */
  private String paymentMethod;

  /** Cash refunded now (split-aware). */
  private BigDecimal cashAmount;

  /** Online / UPI / bank refunded now (split-aware). */
  private BigDecimal onlineAmount;

  /** Portion applied to customer credit balance (reduces receivable). */
  private BigDecimal creditAmount;

  @Data
  public static class RefundItem {
    /**
     * Inventory ID (lotId) of the item to refund.
     */
    private String inventoryId;

    /**
     * The line's sellable ref, for a line sold without a stock lot (a cooked menu dish). Exactly
     * one of this and {@code inventoryId} names the line.
     */
    private String sellableRef;

    /**
     * Which line of the bill, when it holds two of one dish (a table's separate QR orders each add
     * their own). Optional: a row without it names the first line with that lot or ref.
     */
    private String lineRef;

    /**
     * Quantity to refund. Must not exceed the quantity purchased.
     */
    private Integer quantity;
  }
}

