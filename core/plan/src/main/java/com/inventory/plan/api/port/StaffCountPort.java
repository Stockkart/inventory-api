package com.inventory.plan.api.port;

/** Staff data the plan module needs. Implemented by the module that owns employees. */
public interface StaffCountPort {

  /** Staff the shop has to pay for now: the same count the staff limit is checked against. */
  int countedStaff(String shopId);
}
