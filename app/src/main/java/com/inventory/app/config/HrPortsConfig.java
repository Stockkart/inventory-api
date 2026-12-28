package com.inventory.app.config;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.plan.api.Entitlements;
import com.inventory.plan.api.PlanStatus;
import com.inventory.product.service.ShopService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the ports hr declares in {@code com.inventory.hr.api.port} to the modules that own the
 * data. product owns shops and plan owns entitlements, and neither is a dependency of hr, so the
 * composition root connects them (module-boundaries.yml, B6 and B10). Accounts need no port here:
 * hr depends on user and reaches them through {@code com.inventory.user.api.WorkerAccounts}.
 */
@Configuration
public class HrPortsConfig {

  @Bean
  ShopNamePort shopNamePort(ShopService shopService) {
    return shopService::getShopName;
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
