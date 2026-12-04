package com.inventory.plan.utils.constants;

import java.util.List;

public final class PlanPaymentConstants {

  private PlanPaymentConstants() {}

  public static final String PROVIDER_RAZORPAY = "razorpay";
  /** Orders the wallet pays in full; no gateway is involved. */
  public static final String PROVIDER_WALLET = "wallet";
  public static final String PAYMENT_METHOD_WALLET = "WALLET";

  /** Order written, reservations taken. */
  public static final String STATUS_CREATED = "CREATED";
  /** Provider order created; waiting for the customer to pay. */
  public static final String STATUS_PAYMENT_PENDING = "PAYMENT_PENDING";
  /**
   * Payment confirmed, plan not granted yet. Durable before any side effect. The attempt granting it
   * holds {@code claimedAt}; see PaymentOrderStateService#claim.
   */
  public static final String STATUS_PAID = "PAID";
  /** The plan and everything bought with it are granted. */
  public static final String STATUS_FULFILLED = "FULFILLED";
  /** Payment rejected or provider order failed; reservations released. */
  public static final String STATUS_PAYMENT_FAILED = "PAYMENT_FAILED";
  /** Not paid in time; reservations released. */
  public static final String STATUS_EXPIRED = "EXPIRED";
  /** Paid but not granted. Needs an operator; never cleared silently. */
  public static final String STATUS_FULFILMENT_FAILED = "FULFILMENT_FAILED";
  public static final String STATUS_CANCELLED = "CANCELLED";
  /** Paid, then refunded in full (gateway refund, lost dispute, or admin); grants reversed. */
  public static final String STATUS_REFUNDED = "REFUNDED";

  /** Awaiting payment. */
  public static final List<String> OPEN_STATUSES = List.of(STATUS_CREATED, STATUS_PAYMENT_PENDING);
  /** Ended without payment; a late confirmed payment is still accepted from these. */
  public static final List<String> UNPAID_ENDED_STATUSES =
      List.of(STATUS_PAYMENT_FAILED, STATUS_EXPIRED, STATUS_CANCELLED);
  /** Payment confirmed, whatever happened after. */
  public static final List<String> PAID_STATUSES =
      List.of(STATUS_PAID, STATUS_FULFILLED, STATUS_FULFILMENT_FAILED);
  /** The payment went through, so the order has a receipt: paid, granted, grant failed, or refunded. */
  public static final List<String> RECEIPT_STATUSES =
      List.of(STATUS_PAID, STATUS_FULFILLED, STATUS_FULFILMENT_FAILED, STATUS_REFUNDED);
  /**
   * May move to REFUNDED. A PAID order only while no attempt is granting it ({@code claimedAt}
   * unset): a running grant could finish after the reversal, so the refund waits for it (the gateway
   * retries its webhook). See PaymentOrderStateService#markRefunded.
   */
  public static final List<String> REFUNDABLE_STATUSES =
      List.of(STATUS_PAID, STATUS_FULFILLED, STATUS_FULFILMENT_FAILED);

  /** Idempotency-Key header on checkout. */
  public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
  public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;

  /** Audit action for a second captured payment on an order already paid (refund it). */
  public static final String AUDIT_DUPLICATE_CAPTURE = "PLAN_PAYMENT_DUPLICATE_CAPTURE";
  public static final String AUDIT_TARGET_ORDER = "PLAN_PAYMENT_ORDER";

  public static final String CURRENCY_INR = "INR";
  public static final int DEFAULT_CHECKOUT_DURATION_MONTHS = 12;
  /** Razorpay minimum order amount in paise (₹1). */
  public static final int MIN_AMOUNT_PAISE = 100;

  // Payment result page text, one per OrderResult (PROCESSING has two). Fixed copy: an order's own
  // failureReason and refundReason can hold internal text and are never shown to the shop.
  public static final String RESULT_MESSAGE_SUCCESS = "Your payment is complete and your plan is active.";
  public static final String RESULT_MESSAGE_PENDING = "Waiting for Razorpay to confirm your payment.";
  public static final String RESULT_MESSAGE_PROCESSING = "Payment received, applying it to your plan…";
  public static final String RESULT_MESSAGE_NEEDS_SUPPORT =
      "Payment received, but we could not apply it to your plan yet. Contact support with this transaction id;"
          + " you will not be charged again.";
  public static final String RESULT_MESSAGE_FAILED =
      "Payment could not be completed. If any amount was deducted, contact support with this order id.";
  public static final String RESULT_MESSAGE_EXPIRED = "This order closed before payment.";
  public static final String RESULT_MESSAGE_REFUNDED = "This payment was refunded.";
}
