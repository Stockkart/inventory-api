package com.inventory.plugins.hr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.capabilities.SellSurface;
import com.inventory.pluginengine.capabilities.ShopUiCapabilities;
import com.inventory.pluginengine.schema.VerticalSchema;
import java.util.List;
import org.junit.jupiter.api.Test;

class HrUiContributorTest {

  @Test
  void hrCapabilitiesHaveNoSellNavigationAndNoReturns() {
    HrVerticalProperties properties = new HrVerticalProperties();
    properties.setId("hr");
    properties.setVersion("1.0.0");
    PluginRegistry registry =
        new PluginRegistry(List.of(new HrPlugin(properties, new HrUiContributor())));

    // Through the registry: a shop with no contributor falls back to scan-and-sell.
    ShopUiCapabilities capabilities =
        registry.require("HR").getUiContributor().orElseThrow().contribute(new VerticalSchema());

    assertTrue(capabilities.getNavigation().isEmpty());
    // The web only caches capabilities that carry a sell surface.
    assertEquals(SellSurface.SKU_SCAN, capabilities.getSellSurface());
    assertTrue(capabilities.getPurchaseSearch().getFields().isEmpty());
    assertFalse(capabilities.getFeatures().isCustomerReturn());
    assertFalse(capabilities.getFeatures().isVendorReturn());
    assertFalse(capabilities.getFeatures().isManualStock());
    assertFalse(capabilities.getFeatures().isMenuAdmin());
    assertTrue(registry.require("hr").getInventoryValidator().isEmpty());
    assertTrue(registry.require("hr").getInventoryExtensionRepository().isEmpty());
    assertTrue(registry.require("hr").getSearchProvider().isEmpty());
  }
}
