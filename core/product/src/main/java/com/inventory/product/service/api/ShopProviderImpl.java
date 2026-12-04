package com.inventory.product.service.api;

import com.inventory.plan.api.port.ShopPort;
import com.inventory.product.service.ShopService;
import java.util.Collection;
import java.util.List;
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
  public Optional<ReferralShop> findByReferralCode(String referralCode) {
    return shopService.findReferralShopByCode(referralCode).map(ShopProviderImpl::toReferralShop);
  }

  @Override
  public Optional<ReferralShop> getReferralShop(String shopId) {
    return shopService.getReferralShop(shopId).map(ShopProviderImpl::toReferralShop);
  }

  @Override
  public List<ReferralShop> referralShops(Collection<String> shopIds) {
    return shopService.getReferralShops(shopIds).stream().map(ShopProviderImpl::toReferralShop).toList();
  }

  @Override
  public Optional<ReceiptShop> getReceiptShop(String shopId) {
    return shopService.getReceiptShop(shopId).map(info -> new ReceiptShop(info.name(), info.gstin(), info.phone()));
  }

  private static ReferralShop toReferralShop(ShopService.ShopReferralInfo info) {
    return new ReferralShop(info.shopId(), info.name(), info.referralCode(), info.contactEmail(), info.contactPhone());
  }
}
