package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.service.audit.AuditKind;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One row of the admin transaction audit: a plan payment order, or a plan transaction with no order
 * ({@code LEGACY} or {@code GRANT}, {@code transactionId} set, order-only fields null). Amounts include
 * GST and are computed by the API; a {@code GRANT} row carries no money (all money fields null).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditTransactionRow {
  /** Null on an order-less row. */
  private String orderId;
  /** The plan transaction id of an order-less row; null on an order row. */
  private String transactionId;
  private Instant createdAt;
  private Instant paidAt;
  private String shopId;
  private String shopName;
  private AuditKind kind;
  private String planName;
  /** {@code name × qty} of each item, joined by ", ". */
  private String itemSummary;
  private BigDecimal subtotal;
  private BigDecimal discountTotal;
  private BigDecimal upgradeCredit;
  private BigDecimal walletCredit;
  private BigDecimal taxableAmount;
  private BigDecimal gstAmount;
  /** True when the order stored no GST split and it was worked out from the amount. */
  private Boolean gstEstimated;
  /** Charged to the payment method. */
  private BigDecimal amount;
  /** Given back to the payment method; 0 when not refunded. */
  private BigDecimal refundedAmount;
  /** {@code amount − refundedAmount}. */
  private BigDecimal netAmount;
  private String status;
  private boolean latePayment;
  private String failureReason;
  private String receiptNumber;
  private String provider;
  private String providerOrderId;
  private String providerPaymentId;
  private String paymentMethod;
  private Instant refundedAt;
  private String refundReason;
  private RefundSource refundSource;
  /** When the shop agreed that payments are final; null for orders from before it was required. */
  private Instant termsAcceptedAt;
  private String termsVersion;
}
