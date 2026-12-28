package com.inventory.hr.api.port;

import com.inventory.common.entitlement.PlanFeature;

/**
 * Whether a shop's plan lets a request through a {@code @RequiresEntitlement} check, asked by hr
 * without calling the route (team-app-manager R1.1: the Team section is offered only where the
 * routes behind it would answer). Plans belong to a module hr does not depend on, so the
 * implementation is wired above hr (see {@code com.inventory.app.config.HrPortsConfig}).
 */
public interface PlanFeaturePort {

  /**
   * True when the same entitlement check the request pipeline runs for {@code feature} would let
   * the shop's request through (so also true in the LOG_ONLY and OFF enforcement modes).
   */
  boolean allows(String shopId, PlanFeature feature);
}
