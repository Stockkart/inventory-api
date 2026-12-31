package com.inventory.hr.api.port;

/**
 * How many staff a shop's plan pays for. Plans belong to a module hr does not depend on, so the
 * implementation is wired above hr (see {@code com.inventory.app.config.HrPortsConfig}).
 */
public interface StaffLimitPort {

  /** The shop's staff allowance; null = no limit (every shop but HR ones). */
  Integer staffLimit(String shopId);
}
