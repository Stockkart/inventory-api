package com.inventory.hr.domain.model.enums;

/** How the payslip is laid out (payslip-template P3). */
public enum PayslipLayout {
  /** Earnings and deductions side by side (today's payslip, default). */
  STANDARD,
  /** One column, the day counts on one line: fits more on a page. */
  COMPACT
}
