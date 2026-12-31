package com.inventory.plan.service.audit;

import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.rest.dto.response.AuditTransactionRow;
import com.inventory.plan.utils.PlanGstUtils;
import com.inventory.plan.utils.PlanOrderMoney;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Builds, filters and orders the rows of the admin transaction audit. Money rules come from {@link PlanOrderMoney}. */
final class TransactionAuditRows {

  /** A row with the date it sorts by. */
  record Entry(AuditTransactionRow row, Instant sortKey) {
    String id() {
      return row.getOrderId() != null ? row.getOrderId() : row.getTransactionId();
    }
  }

  /** Newest first by the row's date; rows without a date last; then by id. */
  static final Comparator<Entry> NEWEST_FIRST = Comparator
      .comparing(Entry::sortKey, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
      .thenComparing(Entry::id, Comparator.nullsLast(Comparator.<String>naturalOrder()));

  private TransactionAuditRows() {}

  static boolean matches(PlanPaymentOrder order, TransactionAuditQuery q) {
    return (q.status() == null || q.status().equals(order.getStatus()))
        && matchesRefunded(order.getRefundedAt(), q)
        && (q.shopId() == null || q.shopId().equals(order.getShopId()))
        && (q.kind() == null || q.kind() == AuditRules.kindOf(order))
        && (q.query() == null || contains(q.query(), order.getReceiptNumber(), order.getProviderOrderId(),
            order.getProviderPaymentId()));
  }

  /** For an order-less transaction; it has no stored status, so any status filter leaves it out. */
  static boolean matches(PlanTransaction tx, TransactionAuditQuery q) {
    return q.status() == null
        && matchesRefunded(tx.getRefundedAt(), q)
        && (q.shopId() == null || q.shopId().equals(tx.getShopId()))
        && (q.kind() == null || q.kind() == AuditRules.kindOf(tx))
        && (q.query() == null || contains(q.query(), tx.getProviderOrderId(), tx.getProviderPaymentId()));
  }

  /**
   * By paid date: paidAt when it is in the range, else the refund date (an earlier sale refunded in
   * range); by created date: createdAt.
   */
  static Entry entry(PlanPaymentOrder order, TransactionAuditQuery q, BigDecimal ratePercent) {
    Instant key = order.getCreatedAt();
    if (q.dateBy() == TransactionDateBy.PAID) {
      if (order.getPaidAt() != null && q.inRange(order.getPaidAt())) {
        key = order.getPaidAt();
      } else if (order.getRefundedAt() != null) {
        key = order.getRefundedAt();
      }
    }
    return new Entry(row(order, ratePercent), key);
  }

  static Entry entry(PlanTransaction tx, BigDecimal ratePercent) {
    return new Entry(row(tx, ratePercent), tx.getCreatedAt());
  }

  private static AuditTransactionRow row(PlanPaymentOrder order, BigDecimal ratePercent) {
    PlanGstUtils.GstSplit split = PlanOrderMoney.splitOf(order, ratePercent);
    BigDecimal amount = orZero(order.getAmount());
    BigDecimal net = PlanOrderMoney.cashAfterRefunds(order);
    return AuditTransactionRow.builder()
        .orderId(order.getId())
        .createdAt(order.getCreatedAt())
        .paidAt(order.getPaidAt())
        .shopId(order.getShopId())
        .kind(AuditRules.kindOf(order))
        .planName(order.getPlanName())
        .itemSummary(itemSummary(order.getItems()))
        .subtotal(order.getSubtotal())
        .discountTotal(order.getDiscountTotal())
        .upgradeCredit(order.getUpgradeCredit())
        .walletCredit(order.getWalletCredit())
        .taxableAmount(split.taxable())
        .gstAmount(split.gst())
        .gstEstimated(PlanOrderMoney.gstEstimated(order))
        .amount(order.getAmount())
        .refundedAmount(amount.subtract(net))
        .netAmount(net)
        .status(order.getStatus())
        .latePayment(order.isLatePayment())
        .failureReason(order.getFailureReason())
        .receiptNumber(order.getReceiptNumber())
        .provider(order.getProvider())
        .providerOrderId(order.getProviderOrderId())
        .providerPaymentId(order.getProviderPaymentId())
        .paymentMethod(order.getPaymentMethod())
        .refundedAt(order.getRefundedAt())
        .refundReason(order.getRefundReason())
        .refundSource(order.getRefundSource())
        .termsAcceptedAt(order.getTermsAcceptance() == null ? null : order.getTermsAcceptance().getAcceptedAt())
        .termsVersion(order.getTermsAcceptance() == null ? null : order.getTermsAcceptance().getTermsVersion())
        .build();
  }

  /**
   * A legacy row's GST was never stored, so it is split at the configured rate and marked estimated; a
   * refunded legacy row was refunded in full. A grant carries no money.
   */
  private static AuditTransactionRow row(PlanTransaction tx, BigDecimal ratePercent) {
    AuditKind kind = AuditRules.kindOf(tx);
    AuditTransactionRow.AuditTransactionRowBuilder row = AuditTransactionRow.builder()
        .transactionId(tx.getId())
        .createdAt(tx.getCreatedAt())
        .shopId(tx.getShopId())
        .kind(kind)
        .planName(tx.getPlanName())
        .itemSummary(itemSummary(tx.getItems()))
        .provider(tx.getProvider())
        .providerOrderId(tx.getProviderOrderId())
        .providerPaymentId(tx.getProviderPaymentId())
        .paymentMethod(tx.getPaymentMethod())
        .refundedAt(tx.getRefundedAt());
    if (kind == AuditKind.GRANT) {
      return row.build();
    }
    BigDecimal amount = orZero(tx.getAmount());
    BigDecimal refunded = tx.getRefundedAt() != null ? amount : BigDecimal.ZERO;
    PlanGstUtils.GstSplit split = PlanGstUtils.splitInclusive(amount, ratePercent);
    return row
        .subtotal(tx.getSubtotal())
        .discountTotal(tx.getDiscountTotal())
        .upgradeCredit(tx.getUpgradeCredit())
        .walletCredit(tx.getWalletCredit())
        .taxableAmount(split.taxable())
        .gstAmount(split.gst())
        .gstEstimated(true)
        .amount(tx.getAmount())
        .refundedAmount(refunded)
        .netAmount(amount.subtract(refunded))
        .build();
  }

  /** {@code name × qty} per line, with {@code × n years} when more than one, joined by ", "; null without items. */
  static String itemSummary(List<OrderLine> items) {
    if (items == null || items.isEmpty()) {
      return null;
    }
    return items.stream()
        .map(l -> Objects.toString(l.getName() != null ? l.getName() : l.getCode(), "") + " × " + l.getQuantity()
            + (l.getYears() != null && l.getYears() > 1 ? " × " + l.getYears() + " years" : ""))
        .collect(Collectors.joining(", "));
  }

  /** {@code refunded = true}: refundedAt set (any status, partial refunds too); false: not set. */
  private static boolean matchesRefunded(Instant refundedAt, TransactionAuditQuery q) {
    return q.refunded() == null || q.refunded() == (refundedAt != null);
  }

  private static boolean contains(String needle, String... values) {
    String lower = needle.toLowerCase(Locale.ROOT);
    return Stream.of(values).anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(lower));
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
