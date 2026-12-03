package com.inventory.plan.domain.model;

import com.inventory.plan.utils.constants.PlanPaymentConstants;

/**
 * What the payment result page shows for a plan order. Coarser than the raw status and decided here,
 * so the frontend never reads the status itself.
 */
public enum OrderResult {
  /** FULFILLED: the plan and everything bought with it are active. */
  SUCCESS,
  /** CREATED or PAYMENT_PENDING: waiting for Razorpay to confirm a payment. */
  PENDING,
  /**
   * PAID or FULFILMENT_FAILED: the money is in and the plan is being applied (FULFILMENT_FAILED needs
   * an operator). Never offer to pay again.
   */
  PROCESSING,
  /** PAYMENT_FAILED: the payment was rejected or the gateway order could not be created. */
  FAILED,
  /** EXPIRED or CANCELLED: the order ended without a payment. */
  EXPIRED,
  /** REFUNDED: paid, granted, then refunded in full. */
  REFUNDED;

  public static OrderResult of(String status) {
    if (status == null) {
      return EXPIRED;
    }
    return switch (status) {
      case PlanPaymentConstants.STATUS_FULFILLED -> SUCCESS;
      case PlanPaymentConstants.STATUS_CREATED, PlanPaymentConstants.STATUS_PAYMENT_PENDING -> PENDING;
      case PlanPaymentConstants.STATUS_PAID, PlanPaymentConstants.STATUS_FULFILMENT_FAILED -> PROCESSING;
      case PlanPaymentConstants.STATUS_PAYMENT_FAILED -> FAILED;
      case PlanPaymentConstants.STATUS_REFUNDED -> REFUNDED;
      default -> EXPIRED;
    };
  }

  /**
   * True when the order can still change without anyone acting on it: an open order (verify or the
   * webhook may land) or a PAID one being granted. FULFILMENT_FAILED waits for an operator.
   */
  public static boolean polls(String status) {
    return PlanPaymentConstants.STATUS_CREATED.equals(status)
        || PlanPaymentConstants.STATUS_PAYMENT_PENDING.equals(status)
        || PlanPaymentConstants.STATUS_PAID.equals(status);
  }
}
