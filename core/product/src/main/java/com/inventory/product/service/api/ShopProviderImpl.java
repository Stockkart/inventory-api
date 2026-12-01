package com.inventory.product.service.api;

import com.inventory.plan.api.port.ShopPort;
import com.inventory.product.service.ShopService;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Adapter implementation for plan module. Delegates to ShopService (not repository).
 */
@Component
public class ShopProviderImpl implements ShopPort {

  @Autowired
  private ShopService shopService;

  @Override
  public Optional<ShopInfo> getShop(String shopId) {
    return shopService.getShopPlanInfo(shopId)
        .map(info -> new ShopInfo(info.shopId(), info.planId(), info.planExpiryDate()));
  }

  @Override
  public void updatePlan(String shopId, String planId, java.time.Instant expiryDate) {
    shopService.updatePlan(shopId, planId, expiryDate);
  }

  @Override
  public void forEachShop(Consumer<ShopInfo> action) {
    shopService.forEachShopPlanInfo(
        info -> action.accept(new ShopInfo(info.shopId(), info.planId(), info.planExpiryDate())));
  }
}
