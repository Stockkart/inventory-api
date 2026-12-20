package com.inventory.product.rest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import org.junit.jupiter.api.Test;

/** Every table and QR-settings endpoint is behind the QR ordering feature. */
class CafeTableControllerEntitlementTest {

  @Test
  void theCashierQueueControllerNeedsItToo() {
    RequiresEntitlement required = CafeQrCashierController.class.getAnnotation(RequiresEntitlement.class);
    assertNotNull(required);
    assertEquals(PlanFeature.CAFE_QR_ORDERING, required.value());
  }

  @Test
  void theWholeControllerNeedsTheQrOrderingFeature() {
    RequiresEntitlement required = CafeTableController.class.getAnnotation(RequiresEntitlement.class);
    assertNotNull(required);
    assertEquals(PlanFeature.CAFE_QR_ORDERING, required.value());
  }
}
