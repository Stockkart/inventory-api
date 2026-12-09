package com.inventory.plan.domain.model;

/** What a ledger row is: the sale itself, or a follow-up that points at a sale row (spec section 8.7). */
public enum BrokerRowKind {
  SALE, REVIEW_APPROVED, TRAINING_RELEASED, FORFEITED, REVERSED,
  /** A withdrawal request freezing its amount: negative amount, no refRowId. */
  WITHDRAWAL_HOLD,
  /** Follow-up on a hold: the amount was paid out (UTR in the note). */
  WITHDRAWAL_PAID,
  /** Follow-up on a hold: the request was rejected and the amount is available again. */
  WITHDRAWAL_RELEASED
}
