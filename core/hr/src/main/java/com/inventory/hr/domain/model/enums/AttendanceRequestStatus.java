package com.inventory.hr.domain.model.enums;

/** Where an attendance request stands (team-app-requests-notices R2). */
public enum AttendanceRequestStatus {
  /** Waiting for a manager. */
  PENDING,
  /** A manager approved it: the punches were written (source REQUEST). */
  APPROVED,
  /** A manager rejected it; nothing was written. */
  REJECTED,
  /** The worker withdrew it while it was waiting. */
  WITHDRAWN
}
