package com.inventory.product.service.api;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.shopvoucher.api.port.VoucherShopPort;
import com.inventory.plan.api.Entitlements;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.ShopRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** A cafe with table QR ordering in its plan and switched on. */
@Component
public class CafeVoucherShops implements VoucherShopPort {

  @Autowired
  private ShopRepository shops;

  @Autowired
  private CafeQrSettingsRepository settings;

  @Autowired
  private Entitlements entitlements;

  @Override
  public boolean sellsByQr(String shopId) {
    // the two reads by id first: most shops stop here without a plan lookup
    boolean on = settings.findById(shopId).map(CafeQrSettings::isEnabled).orElse(false);
    if (!on || !shops.findById(shopId).map(Shop::getVerticalId).map("cafe"::equals).orElse(false)) {
      return false;
    }
    try {
      entitlements.requireFeature(shopId, PlanFeature.CAFE_QR_ORDERING);
      return true;
    } catch (EntitlementException e) {
      return false;
    }
  }
}
