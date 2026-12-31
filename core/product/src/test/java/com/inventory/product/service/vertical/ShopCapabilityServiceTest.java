package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.capabilities.DefaultSkuScanUiContributor;
import com.inventory.pluginengine.capabilities.FeatureFlags;
import com.inventory.pluginengine.capabilities.ShopUiCapabilities;
import com.inventory.pluginengine.schema.VerticalSchema;
import com.inventory.pricing.api.port.ShopRateRulesPort;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.service.UserShopMembershipService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ShopCapabilityServiceTest {

  @Mock private ShopRepository shopRepository;
  @Mock private SchemaLoader schemaLoader;
  @Mock private PluginRegistry pluginRegistry;
  @Mock private DefaultSkuScanUiContributor defaultSkuScanUiContributor;
  @Mock private ShopValidator shopValidator;
  @Mock private UserShopMembershipService membershipService;
  @Mock private ShopRateRulesPort rateRulesPort;

  @InjectMocks private ShopCapabilityService service;

  @Test
  void anHrShopWithNoShopTypeGetsNoRetailPricing() {
    Shop shop = new Shop();
    shop.setShopId("shop-1");
    shop.setVerticalId("hr");
    shop.setPluginVersion("1.0.0");
    VerticalSchema schema = new VerticalSchema();
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(schemaLoader.load("hr", "1.0.0")).thenReturn(schema);
    when(pluginRegistry.find("hr")).thenReturn(Optional.empty());
    when(defaultSkuScanUiContributor.contribute(schema))
        .thenReturn(
            ShopUiCapabilities.builder()
                .features(FeatureFlags.builder().retailPricing(true).rateRules(true).build())
                .build());
    when(rateRulesPort.rulesFor("shop-1")).thenReturn(List.of());

    FeatureFlags features = service.getShopCapabilities("shop-1", "user-1").getFeatures();

    assertFalse(features.isRetailPricing());
    assertFalse(features.isRateRules());
  }
}
