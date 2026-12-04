package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.OrderPhase;
import com.inventory.plan.domain.model.OrderResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One of the shop's plan orders as the payment result page shows it. Every value the page displays
 * or acts on is decided here; the page never reads {@code status} to choose what to show. Internal
 * text (the order's failure and refund reasons) is never included.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlanOrderResultResponse {

  private String orderId;
  /** Raw order status, for support and logs only. */
  private String status;
  private OrderPhase phase;
  private OrderResult result;
  /** Fixed text for the result, shown under the heading. */
  private String message;
  /** True while the order can still change on its own; the page asks again until it is false. */
  private boolean polling;
  /** razorpay or wallet. */
  private String provider;
  /** Razorpay payment id (pay_...); null when the wallet paid in full or nothing was paid. */
  private String transactionId;
  private String paymentMethod;
  private Instant createdAt;
  private Instant paidAt;
  private String planName;
  private boolean addOnOnly;
  private Integer durationMonths;
  private List<PurchaseLineResponse> items;
  private BigDecimal subtotal;
  private BigDecimal discountTotal;
  private BigDecimal walletCredit;
  private BigDecimal upgradeCredit;
  private String upgradeFromPlanName;
  /** Amount charged, after discounts and credits. */
  private BigDecimal amount;
  private String currency;
  /** End of the term this order granted; null until granted. */
  private Instant validTill;
  /** Plan to buy again from a failed or expired plan order; null for add-on-only and other results. */
  private String retryPlanId;
  private BigDecimal refundedAmount;
  private Instant refundedAt;
  /** GST inside {@code amount}; null when plan.gst-rate-percent is 0. */
  private BigDecimal taxableAmount;
  private BigDecimal gstAmount;
  private BigDecimal gstRatePercent;
  /** The receipt number, or null until the order is paid (and numbered). */
  private String receiptNumber;
  /** True once the payment went through: the receipt PDF can be downloaded. */
  private boolean receiptAvailable;
}
