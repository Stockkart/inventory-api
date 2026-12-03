package com.inventory.hr.domain.model.enums;

/**
 * Kind of an earning line on a payroll line. BASE is the pay of a daily wage, or of a monthly or
 * yearly salary without a salary structure; with one, that pay is split into BASIC, HRA, one
 * ALLOWANCE per fixed allowance and SPECIAL_ALLOWANCE (salary-structure S2).
 */
public enum EarningKind {
  BASE,
  OVERTIME,
  OFF_DAY_WORK,
  BONUS,
  BASIC,
  HRA,
  ALLOWANCE,
  SPECIAL_ALLOWANCE
}
