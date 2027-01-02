package com.inventory.hr.domain.model.enums;

/** What an {@code hr_audit_events} row records (R14.7). */
public enum HrAuditAction {
  ATTENDANCE_SET,
  ATTENDANCE_BULK_SET,
  /**
   * A salary month's days were worked out again from punches (team-app-fixes R16.2): period set,
   * after holds from, to, updated, unchanged and handMarked.
   */
  ATTENDANCE_REDERIVED,
  LEAVE_APPROVED,
  LEAVE_REJECTED,
  LEAVE_CANCELLED,
  /** The worker asked to cancel approved leave (team-app-fixes R8.2). */
  LEAVE_CANCEL_REQUESTED,
  /** The worker withdrew their cancellation request; the leave stays approved (R8.5). */
  LEAVE_CANCEL_WITHDRAWN,
  /** An approver refused the cancellation; the leave stays approved (R8.4). */
  LEAVE_CANCEL_KEPT,
  PAYROLL_FINALISED,
  PAYROLL_REOPENED,
  SALARY_PAID,
  SALARY_PAYMENT_UNDONE,
  ADVANCE_RECORDED,
  ADVANCE_CANCELLED,
  EMPLOYEE_CHANGED,
  /** Login link set, changed or cleared: before/after hold {@code linked} yes/no + userId. */
  EMPLOYEE_LINK_CHANGED,
  /** Email changed: after holds only {@code emailChanged: true}, never the address. */
  EMPLOYEE_EMAIL_CHANGED,
  SETTINGS_CHANGED,
  ROLE_PERMISSIONS_CHANGED,
  /** One person's own HR permissions were set, or reset to their role's (entityId = userId). */
  MEMBER_PERMISSIONS_CHANGED,
  /** A pairing code was created for an employee (by a manager or "self"). */
  PAIRING_CODE_CREATED,
  /** A phone finished pairing: after holds phoneModel, os, pairedBy, consentVersion. */
  DEVICE_PAIRED,
  /** A new phone replaced the employee's paired one: before/after hold the phone models. */
  DEVICE_REPLACED,
  /** A pairing ended: before holds phoneModel; reason is the {@code UnpairReason}. */
  DEVICE_UNPAIRED,
  /** The worker agreed to a newer consent version on an existing pairing. */
  DEVICE_CONSENT_UPDATED,
  /**
   * A worker's join or link request was approved (worker-app R4.11): entity {@code
   * WorkerJoinRequest}, employeeId = the created or linked employee, after holds the outcome and
   * mode.
   */
  JOIN_REQUEST_APPROVED,
  /** A worker's join or link request was rejected (worker-app R4.11): reason holds the text given. */
  JOIN_REQUEST_REJECTED,
  /**
   * A signed-in worker tried a pairing code issued for another employee (worker-app R7.3): written
   * on the code's employee; after holds {@code attemptedByUserId}.
   */
  PAIRING_CODE_REFUSED,
  /** A manager asked a worker for their profile details (worker-app R8.7). */
  PROFILE_REQUESTED,
  /** An employee's QR card was replaced, so the old one stopped working; never holds the code. */
  STAFF_CARD_REPLACED
}
