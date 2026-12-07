package com.inventory.plan.utils;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;

/**
 * Money rules for plan orders, shared by the revenue MIS, purchase history and the admin audit pages so
 * every screen reports the same numbers.
 */
@Slf4j
public final class PlanOrderMoney {

  /** Paid, whatever happened after, including a later refund. */
  public static final List<String> SOLD_STATUSES = Stream.concat(PlanPaymentConstants.PAID_STATUSES.stream(),
      Stream.of(PlanPaymentConstants.STATUS_REFUNDED)).toList();

  private PlanOrderMoney() {}

  /** The order's own GST rate, else the fallback. */
  public static BigDecimal rateOf(PlanPaymentOrder order, BigDecimal fallbackPercent) {
    return order.getGstRatePercent() != null ? order.getGstRatePercent() : fallbackPercent;
  }

  /** The order's stored split, else its amount split at the order's or the configured rate. */
  public static PlanGstUtils.GstSplit splitOf(PlanPaymentOrder order, BigDecimal ratePercent) {
    if (!gstEstimated(order)) {
      return new PlanGstUtils.GstSplit(order.getTaxableAmount(), order.getGstAmount());
    }
    return PlanGstUtils.splitInclusive(order.getAmount(), rateOf(order, ratePercent));
  }

  /** True when the order has no stored split, so {@link #splitOf} computes it. */
  public static boolean gstEstimated(PlanPaymentOrder order) {
    return order.getTaxableAmount() == null || order.getGstAmount() == null;
  }

  /**
   * What a refund gave back. Gateway refunds are counted into refundedAmount as they arrive. An admin
   * refund or a lost chargeback is a full refund of the order, so it counts the whole amount when
   * nothing was counted. Anything else without a counted amount (e.g. an older row with no refund
   * source) counts 0 and is logged, rather than assuming a full refund.
   */
  public static BigDecimal refundValue(PlanPaymentOrder order) {
    if (order.getRefundedAmount() != null && order.getRefundedAmount().signum() > 0) {
      return order.getRefundedAmount();
    }
    if (order.getRefundSource() == RefundSource.ADMIN || order.getRefundSource() == RefundSource.GATEWAY_DISPUTE) {
      return orZero(order.getAmount());
    }
    log.warn("Refunded order {} has no refunded amount (source {}); counted as 0 in the plan MIS",
        order.getId(), order.getRefundSource());
    return BigDecimal.ZERO;
  }

  /** Wallet credit given back: all of it when the order is REFUNDED, otherwise none. */
  public static BigDecimal walletReturned(PlanPaymentOrder order) {
    return PlanPaymentConstants.STATUS_REFUNDED.equals(order.getStatus()) ? orZero(order.getWalletCredit())
        : BigDecimal.ZERO;
  }

  /** Cash charged minus what was refunded to the payment method; never negative. */
  public static BigDecimal cashAfterRefunds(PlanPaymentOrder order) {
    if (!hasRefund(order)) {
      return orZero(order.getAmount());
    }
    return orZero(order.getAmount()).subtract(refundValue(order)).max(BigDecimal.ZERO);
  }

  /** Any sign the order was refunded; keeps refundValue's warning for orders that never were. */
  private static boolean hasRefund(PlanPaymentOrder order) {
    return order.getRefundedAt() != null
        || PlanPaymentConstants.STATUS_REFUNDED.equals(order.getStatus())
        || (order.getRefundedAmount() != null && order.getRefundedAmount().signum() > 0)
        || order.getRefundSource() != null;
  }

  /** Wallet credit used minus what was returned to the wallet; never negative. */
  public static BigDecimal walletAfterRefunds(PlanPaymentOrder order) {
    return orZero(order.getWalletCredit()).subtract(walletReturned(order)).max(BigDecimal.ZERO);
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
