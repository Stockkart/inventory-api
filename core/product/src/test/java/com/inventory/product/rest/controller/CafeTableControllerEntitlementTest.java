package com.inventory.product.rest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.common.exception.BaseException;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.service.vertical.CafeTableService;
import com.inventory.user.api.ShopPermissions;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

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

  @Test
  void settingsDeleteAndQrRegenerateAreOwnerOnly() {
    CafeTableService service = mock(CafeTableService.class);
    ShopPermissions rbac = mock(ShopPermissions.class);
    when(rbac.hasOwnerAccess("shop-1", "cashier")).thenReturn(false);
    CafeTableController controller = new CafeTableController(service, rbac);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("userId", "cashier");
    request.setAttribute("shopId", "shop-1");

    assertThrows(BaseException.class, () -> controller.saveSettings(new CafeQrSettingsRequest(), request));
    assertThrows(BaseException.class, () -> controller.delete("t1", request));
    assertThrows(BaseException.class, () -> controller.regenerateQr("t1", request));
    verifyNoInteractions(service);
  }
}
