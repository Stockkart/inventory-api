package com.inventory.hr.api;

/** The staff a shop pays for, for the modules that sell and show the staff allowance. */
public interface StaffHeadcount {

  /**
   * Employees who are ACTIVE, or EXITED with a leaving date after today (Asia/Kolkata). The
   * owner's own linked record is not counted.
   */
  int countedStaff(String shopId);
}
