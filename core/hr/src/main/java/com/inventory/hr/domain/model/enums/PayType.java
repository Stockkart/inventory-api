package com.inventory.hr.domain.model.enums;

/**
 * Monthly salary, daily wage (R4.2) or a yearly CTC (salary-structure S1): ANNUAL is paid as
 * CTC ÷ 12 a month (less the employer's PF and ESI once those exist) and otherwise behaves like
 * MONTHLY.
 */
public enum PayType {
  MONTHLY,
  DAILY,
  ANNUAL
}
