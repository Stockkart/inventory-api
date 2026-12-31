package com.inventory.plugins.hr;

import com.inventory.common.constants.VerticalIds;
import com.inventory.pluginengine.capabilities.FeatureFlags;
import com.inventory.pluginengine.capabilities.PurchaseSearchConfig;
import com.inventory.pluginengine.capabilities.SellSurface;
import com.inventory.pluginengine.capabilities.ShopUiCapabilities;
import com.inventory.pluginengine.capabilities.VerticalUiContributor;
import com.inventory.pluginengine.schema.VerticalSchema;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class HrUiContributor implements VerticalUiContributor {

  @Override
  public String getVerticalId() {
    return VerticalIds.HR;
  }

  @Override
  public ShopUiCapabilities contribute(VerticalSchema schema) {
    return ShopUiCapabilities.builder()
        // Nothing is sold; clients treat a missing surface as not loaded, so keep the default one.
        .sellSurface(SellSurface.SKU_SCAN)
        .navigation(List.of())
        .features(FeatureFlags.builder().customerReturn(false).vendorReturn(false).build())
        .purchaseSearch(PurchaseSearchConfig.builder().fields(List.of()).build())
        .build();
  }
}
