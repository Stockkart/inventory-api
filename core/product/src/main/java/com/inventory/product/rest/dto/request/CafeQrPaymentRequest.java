package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** Money the cashier took (payment) or handed back (refund) on one QR order. */
@Data
public class CafeQrPaymentRequest {
  /** CASH, UPI, BANK or CARD, as Sell. Used when {@code legs} is empty (older screens, refunds). */
  private String mode;
  private BigDecimal amount;
  /** Payments only: one leg, or Cash plus one other mode, saved together. */
  private List<Leg> legs;
  /** Payments only, optional: cash the customer handed over for the cash leg. Change is computed. */
  private BigDecimal cashReceived;
  /** Refunds only. */
  private String reason;

  @Data
  public static class Leg {
    private String mode;
    private BigDecimal amount;
  }
}
