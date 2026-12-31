package com.inventory.plan.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.service.EntitlementService;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlanStatusImplTest {

  @Mock private EntitlementService entitlementService;

  @InjectMocks
  private PlanStatusImpl planStatus;

  @Test
  void onlyAnHrShopIsAnHrShop() {
    when(entitlementService.resolve("hr-shop")).thenReturn(entitlements("hr"));
    when(entitlementService.resolve("pharmacy")).thenReturn(entitlements("medical"));
    // an unknown shop resolves with no business type
    when(entitlementService.resolve("nope")).thenReturn(entitlements(null));

    assertThat(planStatus.isHrShop("hr-shop")).isTrue();
    assertThat(planStatus.isHrShop("pharmacy")).isFalse();
    assertThat(planStatus.isHrShop("nope")).isFalse();
  }

  private static ShopEntitlements entitlements(String verticalId) {
    return new ShopEntitlements("shop-1", null, null, EntitlementSource.TRIAL, Set.of(), null, null, null,
        Set.of(), verticalId, null);
  }
}
