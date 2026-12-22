package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import lombok.Data;

/** Money the cashier took (payment) or handed back (refund) on one QR order. */
@Data
public class CafeQrPaymentRequest {
  /** CASH, UPI, BANK or CARD, as Sell. */
  private String mode;
  private BigDecimal amount;
  /** Refunds only. */
  private String reason;
}
