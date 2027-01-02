package com.inventory.hr.domain.model.enums;

/** In-app HR notification type (R6.9; worker-app R10.2). */
public enum HrNotificationType {
  LEAVE_REQUESTED,
  LEAVE_APPROVED,
  LEAVE_REJECTED,
  /** To the shop's APPROVE_LEAVE holders: a worker asked to cancel approved leave (R8.3). */
  LEAVE_CANCEL_REQUESTED,
  /** To the worker: the cancellation was approved; the days are back (R8.4). */
  LEAVE_CANCEL_APPROVED,
  /** To the worker: the cancellation was refused; the leave stays approved (R8.4). */
  LEAVE_CANCEL_KEPT,
  /** To the shop's approvers: a worker asked to join (text: worker's name only). */
  JOIN_REQUEST_RECEIVED,
  /** To the worker: a join request was approved, created or linked (text: shop name; R10.2). */
  JOIN_REQUEST_APPROVED,
  /** To the worker: a join request was rejected (text: shop name and the reason, if any). */
  JOIN_REQUEST_REJECTED,
  /** To the worker: the shop asked for their profile details (worker-app R8.7). */
  PROFILE_REQUESTED,
  /**
   * To the shop's ADD_EDIT_EMPLOYEES holders: a worker asked to change their name or phone
   * (team-app-fixes R10.3; text: the worker's name only).
   */
  PROFILE_CHANGE_REQUESTED,
  /** To the worker: their name/phone change was approved and applied. */
  PROFILE_CHANGE_APPROVED,
  /** To the worker: their name/phone change was rejected (text: shop name and the note). */
  PROFILE_CHANGE_REJECTED,
  /** To the shop's MARK_ATTENDANCE holders: a worker asked to mark attendance (phase 2). */
  ATTENDANCE_REQUESTED,
  /** To the worker: their attendance request was approved. */
  ATTENDANCE_REQUEST_APPROVED,
  /** To the worker: their attendance request was rejected (text: the day and the note). */
  ATTENDANCE_REQUEST_REJECTED,
  /** To each recipient: a notice from the shop (text: its title; phase 3). */
  NOTICE,
  /**
   * To the shop's APPROVE_LEAVE / MARK_ATTENDANCE holders: the pay cycle's attendance closes soon
   * (payroll-cycle P3.1).
   */
  ATTENDANCE_CLOSING_SOON,
  /** To each linked worker: ask for this cycle's leave before it closes (payroll-cycle P3.1). */
  LEAVE_DEADLINE_SOON,
  /** To the shop's RUN_PAYROLL holders: the closed cycle is ready to review (P3.2). */
  PAYROLL_REVIEW_OPEN,
  /** To the shop's RUN_PAYROLL holders: the review window passed without a submit (P3.3). */
  PAYROLL_REVIEW_OVERDUE,
  /** To each linked worker of a finalised run: their payslip is ready (team-app-pay A3.1). */
  PAYSLIP_READY,
  /** To each linked worker whose salary was recorded as paid (team-app-pay A3.2). */
  SALARY_PAID,
  /**
   * To the shop's RUN_PAYROLL holders: a worker says something looks wrong in the month under
   * review (team-app-pay A6.2; text: name, month, date and note).
   */
  PAY_QUERY,
  /**
   * To the worker: their employee's Attendance app pairing was replaced by a pairing on another
   * phone, so the old phone no longer punches (team-app-fixes R7.3). Text: no phone details.
   */
  DEVICE_REPLACED,
  /**
   * An employee has been away from the shop area longer than the shop's limit while checked in
   * (away-alerts L4.3): APPROVERS row, shown to MARK_ATTENDANCE holders.
   */
  PRESENCE_AWAY,
  /** The same stretch, told to the worker (away-alerts L4.3): USER row of the worker's login. */
  PRESENCE_AWAY_SELF,
  /**
   * To the worker: somebody marked, changed or cleared their attendance by hand (text: the day,
   * its status and times; one row per worker and save).
   */
  ATTENDANCE_MARKED
}
