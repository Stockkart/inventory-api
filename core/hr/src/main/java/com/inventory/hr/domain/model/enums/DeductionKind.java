package com.inventory.hr.domain.model.enums;

/** Kind of a deduction line on a payroll line. */
public enum DeductionKind {
  ADVANCE,
  OTHER,
  /** Employee PF (statutory T2). */
  PF,
  /** Employee ESI (statutory T3). */
  ESI,
  /** Professional tax (statutory T4). */
  PROFESSIONAL_TAX
}
