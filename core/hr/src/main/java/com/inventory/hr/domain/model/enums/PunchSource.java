package com.inventory.hr.domain.model.enums;

/**
 * Where a punch came from. SELF (My HR, no longer written), BIOMETRIC_APP (the Attendance app) and
 * REQUEST (an approved attendance request) and CARD (a scanned staff card) are written;
 * DEVICE_FILE and BRIDGE stay reserved for biometric machines.
 */
public enum PunchSource {
  SELF,
  /** The Attendance app on a paired phone, signed after the phone's own biometric check (R5). */
  BIOMETRIC_APP,
  /**
   * A worker's attendance request approved by a manager (team-app-requests-notices R2): the times
   * the manager approved, on the day asked for.
   */
  REQUEST,
  /** The employee's printed QR card, scanned and confirmed by a manager in the Team app. */
  CARD,
  DEVICE_FILE,
  BRIDGE
}
