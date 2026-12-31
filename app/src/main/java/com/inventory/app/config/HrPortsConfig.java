package com.inventory.app.config;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.hr.api.StaffHeadcount;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.api.port.StaffLimitPort;
import com.inventory.plan.api.Entitlements;
import com.inventory.plan.api.PlanStatus;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.product.service.ShopService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the ports hr declares in {@code com.inventory.hr.api.port} to the modules that own the
 * data, and the one port plan declares for hr's data ({@code StaffCountPort}). product owns shops
 * and plan owns entitlements, and neither is a dependency of hr, so the composition root connects
 * them (module-boundaries.yml, B6 and B10). Accounts need no port here:
 * hr depends on user and reaches them through {@code com.inventory.user.api.WorkerAccounts}.
 */
@Configuration
public class HrPortsConfig {

  @Bean
  ShopNamePort shopNamePort(ShopService shopService) {
    return shopService::getShopName;
  }

  /** hr refuses a save that would take an HR shop past what its plan pays for. */
  @Bean
  StaffLimitPort staffLimitPort(Entitlements entitlements) {
    return entitlements::staffLimit;
  }

  /**
   * The other direction: plan shows and sells against hr's count. hr's bean is looked up per call:
   * it needs {@link StaffLimitPort}, which needs Entitlements, which needs this bean.
   */
  @Bean
  StaffCountPort staffCountPort(ObjectProvider<StaffHeadcount> headcount) {
    return shopId -> headcount.getObject().countedStaff(shopId);
  }

  /**
   * The very checks {@code EntitlementInterceptor} and {@code PlanExpiryInterceptor} run, so the
   * Team section follows the enforcement mode and plan expiry exactly like the HR routes do
   * (team-app-manager R1.1).
   */
  @Bean
  PlanFeaturePort planFeaturePort(Entitlements entitlements, PlanStatus planStatus) {
    return new PlanFeaturePort() {
      @Override
      public boolean allows(String shopId, PlanFeature feature) {
        try {
          entitlements.requireFeature(shopId, feature);
          return true;
        } catch (EntitlementException e) {
          return false;
        }
      }

      @Override
      public boolean expired(String shopId) {
        return planStatus.isPlanExpired(shopId);
      }
    };
  }

}
