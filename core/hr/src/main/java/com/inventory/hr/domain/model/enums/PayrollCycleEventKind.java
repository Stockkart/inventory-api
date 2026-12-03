package com.inventory.hr.domain.model.enums;

/** A payroll-cycle reminder, sent once per shop and cycle (payroll-cycle P3). */
public enum PayrollCycleEventKind {
  /** N days before the cycle's last day: approvers and workers. */
  CLOSING_SOON,
  /** The day after the close: the payroll people. */
  REVIEW_OPEN,
  /** The day after the review window, not finalised: the payroll people. */
  REVIEW_OVERDUE
}
