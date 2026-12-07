package com.inventory.plan.service.audit;

import java.util.Locale;

/**
 * Which date places a transaction row in the range. {@code PAID} matches Revenue MIS: sold orders by
 * paidAt, refunds by refundedAt. {@code CREATED} shows every attempt, paid or not, by createdAt.
 */
public enum TransactionDateBy {
  PAID,
  CREATED;

  /** As written in the request and the totals: {@code paid} or {@code created}. */
  public String param() {
    return name().toLowerCase(Locale.ROOT);
  }
}
