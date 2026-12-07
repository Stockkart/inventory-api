package com.inventory.plan.service.audit;

/** Sort orders of the audit shop list. */
public enum ShopAuditSort {
  /** Soonest expiry first, shops without an expiry last. */
  EXPIRES_AT,
  NAME,
  /** Most recent payment first, never-paid last. */
  LAST_PAID_AT
}
