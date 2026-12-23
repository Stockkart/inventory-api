package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.menu.MenuVerticalValidator;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.UpsertShopMenuRequest;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Saving the menu changes prices and dishes, so only the owner, a manager or an admin may. */
class ShopMenuServiceManagerOnlyTest {

  private ShopMenuRepository shopMenuRepository;
  private ShopPermissions permissions;
  private ShopMenuService service;

  @BeforeEach
  void setUp() {
    shopMenuRepository = mock(ShopMenuRepository.class);
    ShopRepository shopRepository = mock(ShopRepository.class);
    PluginRegistry pluginRegistry = mock(PluginRegistry.class);
    UserShopMembershipService membership = mock(UserShopMembershipService.class);
    permissions = mock(ShopPermissions.class);

    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(membership.hasAccess(any(), any())).thenReturn(true);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    when(plugin.getMenuVerticalValidator())
        .thenReturn(Optional.of(mock(MenuVerticalValidator.class)));
    when(pluginRegistry.find("cafe")).thenReturn(Optional.of(plugin));
    when(shopMenuRepository.save(any())).thenAnswer(i -> i.getArgument(0));

    service =
        new ShopMenuService(
            shopMenuRepository,
            shopRepository,
            mock(InventoryRepository.class),
            pluginRegistry,
            mock(SchemaLoader.class),
            mock(ShopValidator.class),
            membership,
            permissions);
  }

  @Test
  void aCashierCannotSaveTheMenu() {
    when(permissions.hasManagerAccess("shop-1", "cashier")).thenReturn(false);

    BaseException e =
        assertThrows(
            BaseException.class,
            () -> service.upsertShopMenu("shop-1", "cashier", request()));

    assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    verify(shopMenuRepository, never()).save(any());
  }

  @Test
  void anOwnerOrManagerCanSaveTheMenu() {
    when(permissions.hasManagerAccess("shop-1", "boss")).thenReturn(true);

    service.upsertShopMenu("shop-1", "boss", request());

    verify(shopMenuRepository).save(any());
  }

  private static UpsertShopMenuRequest request() {
    UpsertShopMenuRequest request = new UpsertShopMenuRequest();
    request.setSections(List.of());
    return request;
  }
}
