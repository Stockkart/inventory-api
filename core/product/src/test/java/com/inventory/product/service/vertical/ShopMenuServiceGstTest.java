package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.menu.MenuVerticalValidator;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.UpsertShopMenuRequest;
import com.inventory.product.rest.dto.response.ShopMenuResponse;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.util.ArrayList;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** "Menu prices include GST": true until the shop chooses, kept when a save does not name it. */
class ShopMenuServiceGstTest {

  private ShopMenuRepository shopMenuRepository;
  private ShopMenuService service;
  private ShopMenuDocument stored;

  @BeforeEach
  void setUp() {
    shopMenuRepository = mock(ShopMenuRepository.class);
    ShopRepository shopRepository = mock(ShopRepository.class);
    PluginRegistry pluginRegistry = mock(PluginRegistry.class);
    UserShopMembershipService membershipService = mock(UserShopMembershipService.class);
    Shop shop = new Shop();
    shop.setShopId("shop-1");
    shop.setVerticalId("cafe");
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(membershipService.hasAccess(any(), any())).thenReturn(true);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    when(plugin.getMenuVerticalValidator())
        .thenReturn(Optional.of(mock(MenuVerticalValidator.class)));
    when(pluginRegistry.find("cafe")).thenReturn(Optional.of(plugin));
    when(shopMenuRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    stored = new ShopMenuDocument();
    stored.setId("menu-1");
    stored.setShopId("shop-1");
    stored.setVerticalId("cafe");
    stored.setRevision(1);
    stored.setSections(new ArrayList<>());
    when(shopMenuRepository.findByShopIdAndVerticalId("shop-1", "cafe"))
        .thenReturn(Optional.of(stored));
    service =
        new ShopMenuService(
            shopMenuRepository,
            shopRepository,
            mock(InventoryRepository.class),
            pluginRegistry,
            mock(SchemaLoader.class),
            mock(ShopValidator.class),
            membershipService,
            mock(ShopPermissions.class, invocation -> Boolean.TRUE));
  }

  private static UpsertShopMenuRequest save(Boolean includeGst) {
    UpsertShopMenuRequest req = new UpsertShopMenuRequest();
    req.setRevision(1);
    req.setSections(new ArrayList<>());
    req.setMenuPricesIncludeGst(includeGst);
    return req;
  }

  @Test
  void aMenuThatNeverChoseReadsAsInclusive() {
    assertTrue(service.getShopMenu("shop-1", "u1").isMenuPricesIncludeGst());
  }

  @Test
  void aSaveCanTurnItOffAndOnAgain() {
    ShopMenuResponse off = service.upsertShopMenu("shop-1", "u1", save(false));
    assertFalse(off.isMenuPricesIncludeGst());
    stored.setRevision(off.getRevision());
    UpsertShopMenuRequest on = save(true);
    on.setRevision(off.getRevision());
    assertTrue(service.upsertShopMenu("shop-1", "u1", on).isMenuPricesIncludeGst());
  }

  @Test
  void aSaveThatDoesNotNameItLeavesTheChoiceAlone() {
    stored.setMenuPricesIncludeGst(false);
    ShopMenuResponse saved = service.upsertShopMenu("shop-1", "u1", save(null));
    assertFalse(saved.isMenuPricesIncludeGst());
    assertEquals(Boolean.FALSE, stored.getMenuPricesIncludeGst());
  }
}
