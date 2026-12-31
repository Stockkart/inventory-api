package com.inventory.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.hr.api.port.StaffLimitPort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.service.StaffLimitGuard;
import com.inventory.plan.api.PlanStatus;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.service.EffectivePlanResolver;
import com.inventory.plan.service.EntitlementGuard;
import com.inventory.plan.service.EntitlementService;
import com.inventory.plan.service.OcrMeteringService;
import com.inventory.plan.service.ShopAddOnService;
import com.inventory.plan.service.UsageService;
import com.inventory.plan.service.api.EntitlementsImpl;
import com.inventory.product.service.ShopService;
import com.inventory.user.api.ShopOwners;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

class HrPortsConfigTest {

  /**
   * The real beans on both sides of the staff ports, with circular references refused as Spring
   * Boot does: plan's guard needs hr's count, and hr's guard needs plan's entitlements.
   */
  @Test
  void theStaffLimitAndTheStaffCountCrossBetweenHrAndPlan() {
    EntitlementService entitlements = mock(EntitlementService.class);
    when(entitlements.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", "att",
        "HR_ATTENDANCE", EntitlementSource.PLAN, Set.of(), null, null, null, Set.of(), "hr", 8));
    MongoTemplate mongo = mock(MongoTemplate.class);
    when(mongo.count(any(Query.class), eq(Employee.class))).thenReturn(5L);
    ShopOwners owners = mock(ShopOwners.class);
    when(owners.ownersOf(List.of("shop-1"))).thenReturn(Map.of());

    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
      // singletons, not bean definitions: a mock must not have its own fields autowired
      for (Object mocked : new Object[] {entitlements, mongo, owners, mock(ShopService.class),
          mock(PlanStatus.class), mock(UsageService.class), mock(ShopAddOnService.class),
          mock(EffectivePlanResolver.class), mock(OcrMeteringService.class)}) {
        context.getBeanFactory().registerSingleton(mocked.getClass().getName(), mocked);
      }
      context.register(HrPortsConfig.class, EntitlementsImpl.class, EntitlementGuard.class,
          StaffLimitGuard.class);
      context.refresh();

      assertEquals(8, context.getBean(StaffLimitPort.class).staffLimit("shop-1"));
      assertEquals(5, context.getBean(StaffCountPort.class).countedStaff("shop-1"));
    }
  }
}
