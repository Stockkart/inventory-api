package com.inventory.plan.service.audit;

/** What a plan payment row is, for the admin audit pages. */
public enum AuditKind {
  PLAN,
  ADD_ON_ONLY,
  UPGRADE,
  GRANT,
  LEGACY
}
