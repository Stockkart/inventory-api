package com.inventory.common.audit;

/** Where a privileged change came from. */
public enum AuditSource {
  ADMIN_UI,
  BROKER_UI,
  SYSTEM,
  MIGRATION
}
