package com.inventory.plan.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Checkout order created before a plan payment is collected. Moves through the states in
 * {@link com.inventory.plan.utils.constants.PlanPaymentConstants}; every move is a conditional
 * update on the current status.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "plan_payment_orders")
public class PlanPaymentOrder {

  @Id
  private String id;
  private String shopId;
  private String planId;
  /** Null for legacy plans without a catalogue code. */
  private String planCode;
  private String planName;
  /**
   * Add-ons bought on their own (no plan line). planId/planCode/planName are then the shop's plan at
   * checkout, which the order does not grant or extend.
   */
  private boolean addOnOnly;
  /**
   * Add-on-only orders: end of the paid term the cart was priced against. Annual add-ons end then,
   * even if the shop renews before fulfilment. Null for plan orders (their term comes from the grant).
   */
  private Instant termEndsAt;
  /** What the customer is charged: the priced cart's grand total. */
  private BigDecimal amount;
  private String currency;
  private Integer durationMonths;
  private List<OrderLine> items;
  private BigDecimal subtotal;
  private BigDecimal discountTotal;
  private BigDecimal walletCredit;
  /**
   * Upgrade mid-term: the unused value of the plan it replaces, already taken off {@code amount}
   * (UpgradeCreditService). Null when the order is not an upgrade.
   */
  private BigDecimal upgradeCredit;
  private String upgradeFromPlanCode;
  private String upgradeFromPlanName;
  private Long upgradeDaysLeft;
  /**
   * GST inside {@code amount} (prices are tax-inclusive), split when the order is created:
   * taxableAmount + gstAmount == amount. Null on orders created before the split was stored; readers
   * then split {@code amount} at the configured rate ({@code PlanGstUtils}).
   */
  private BigDecimal taxableAmount;
  private BigDecimal gstAmount;
  /** GST rate the split used, in percent. */
  private BigDecimal gstRatePercent;
  private Integer pricingVersion;
  /** Null on orders created before the no-refund agreement was required. */
  private TermsAcceptance termsAcceptance;
  /** Client-chosen key; a retry with the same key and cart returns this order. */
  private String idempotencyKey;
  /** Hash of the canonical cart, to reject a reused key with a different cart. */
  private String requestHash;
  /** Payment gateway id, e.g. razorpay. */
  private String provider;
  private String providerOrderId;
  private String providerPaymentId;
  private String paymentMethod;
  /** See PlanPaymentConstants.STATUS_*. */
  private String status;
  /** Unpaid by then: EXPIRED, reservations released. */
  private Instant expiresAt;
  /** Paid after it had failed, expired or been cancelled; reservations must be taken again. */
  private boolean latePayment;
  /**
   * When the order's reservations were given back after it ended unpaid; set atomically while the
   * order is still ended, so a late payment and the release cannot both win. Null: still held
   * (or the order ended before this field existed).
   */
  private Instant reservationsReleasedAt;
  /**
   * Set while one attempt is granting this PAID order (the status stays PAID); a claim older than
   * the lease is a crashed attempt and may be re-taken. Cleared when an attempt fails.
   */
  private Instant claimedAt;
  private int fulfilmentAttempts;
  private String failureReason;
  private Instant createdAt;
  private Instant updatedAt;
  private Instant paidAt;
  /** {@code SKR/<financial year>/<sequence>}, set once when the order is paid; null until then. */
  private String receiptNumber;
  private Instant fulfilledAt;
  /** Sum of distinct gateway refunds seen; a partial refund leaves the order's grants in place. */
  private BigDecimal refundedAmount;
  /** Gateway refund ids already counted into refundedAmount. */
  private List<String> refundIds;
  private Instant refundedAt;
  private RefundSource refundSource;
  private String refundReason;
  private String refundedByUserId;
}
