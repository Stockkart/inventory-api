package com.inventory.hr.domain.model.enums;

import java.util.List;

/** Leave request status (R6.8; team-app-fixes R8). */
public enum LeaveRequestStatus {
  PENDING,
  APPROVED,
  REJECTED,
  CANCELLED,
  /**
   * Approved leave the worker asked to cancel (team-app-fixes R8.2). Until an approver decides it
   * is still approved leave in every way: it shows on the register, counts in payroll and against
   * the balance, and blocks overlapping requests. Approve cancellation → {@link #CANCELLED}; keep
   * leave or the worker's withdrawal → {@link #APPROVED}.
   */
  CANCEL_REQUESTED;

  /** Statuses whose days are taken: {@link #APPROVED} and {@link #CANCEL_REQUESTED}. */
  public static final List<LeaveRequestStatus> TAKEN = List.of(APPROVED, CANCEL_REQUESTED);

  /** True for {@link #TAKEN} statuses. */
  public boolean isTaken() {
    return this == APPROVED || this == CANCEL_REQUESTED;
  }
}
