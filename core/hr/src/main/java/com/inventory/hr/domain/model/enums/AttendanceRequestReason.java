package com.inventory.hr.domain.model.enums;

/** Why the worker could not check in with the app (team-app-requests-notices R2.1). */
public enum AttendanceRequestReason {
  NO_INTERNET,
  PHONE_NOT_WORKING,
  FORGOT,
  /** Needs a note. */
  OTHER
}
