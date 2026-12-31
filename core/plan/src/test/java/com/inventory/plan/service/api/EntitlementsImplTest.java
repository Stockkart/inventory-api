package com.inventory.plan.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.service.EntitlementGuard;
import com.inventory.plan.service.EntitlementService;
import com.inventory.plan.service.OcrMeteringService;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EntitlementsImplTest {

  @Mock private EntitlementGuard entitlementGuard;
  @Mock private OcrMeteringService ocrMeteringService;
  @Mock private EntitlementService entitlementService;

  @InjectMocks
  private EntitlementsImpl entitlements;

  @Test
  void staffLimitIsTheShopsResolvedAllowance() {
    when(entitlementService.resolve("hr-shop")).thenReturn(withStaffLimit(8));
    when(entitlementService.resolve("pharmacy")).thenReturn(withStaffLimit(null));

    assertThat(entitlements.staffLimit("hr-shop")).isEqualTo(8);
    assertThat(entitlements.staffLimit("pharmacy")).isNull();
  }

  private static ShopEntitlements withStaffLimit(Integer staffLimit) {
    return new ShopEntitlements("shop-1", null, null, EntitlementSource.PLAN, Set.of(), null, null, null,
        Set.of(), null, staffLimit);
  }
}
