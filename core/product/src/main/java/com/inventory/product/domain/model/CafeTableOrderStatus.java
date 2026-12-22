package com.inventory.product.domain.model;

import java.util.Set;

public enum CafeTableOrderStatus {
  /** Pay first, nothing paid yet. */
  AWAITING_PAYMENT,
  /** Pay first; the guest says they paid, the cashier has not confirmed. */
  CUSTOMER_SAYS_PAID,
  /** Ready for the cashier to print the KOT. */
  READY,
  /** KOT printed; the order's lines are on the group's bill. */
  SENT,
  REJECTED;

  /** "Open" for the caps: anything not finished. */
  public static final Set<CafeTableOrderStatus> OPEN = Set.of(AWAITING_PAYMENT, CUSTOMER_SAYS_PAID, READY);
}
