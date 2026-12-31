package com.inventory.plan.api;

import com.inventory.common.entitlement.PlanFeature;

/** Plan entitlement checks other modules and the request pipeline may run. */
public interface Entitlements {

  /** Throws (in ENFORCE mode) when the shop's plan does not grant {@code feature}. */
  void requireFeature(String shopId, PlanFeature feature);

  /** Throws (in ENFORCE mode) when the shop has no OCR units left this period. */
  void requireOcrUnit(String shopId);

  /**
   * Staff the shop's plan and extra-staff add-ons cover; null means no limit. Null also covers a
   * plan or trial that has ended: there is no paid term to limit, and the expiry check is what stops
   * the shop then.
   */
  Integer staffLimit(String shopId);

  /** Counts one processed invoice against the shop's OCR quota. */
  void recordOcrUnit(String shopId);
}
