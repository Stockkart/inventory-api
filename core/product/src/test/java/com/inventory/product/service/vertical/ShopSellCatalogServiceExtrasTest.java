package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.response.SellCatalogResponse;
import com.inventory.product.rest.dto.response.ShopMenuResponse;
import com.inventory.product.service.InventoryService;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.service.UserShopMembershipService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The Sell screen never lists a dish no valid order of exists. */
class ShopSellCatalogServiceExtrasTest {

  @Test
  void aDishWhoseRequiredGroupHasNothingLeftIsLeftOut() {
    ShopMenuService menuService = mock(ShopMenuService.class);
    ShopRepository shops = mock(ShopRepository.class);
    UserShopMembershipService membership = mock(UserShopMembershipService.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById("shop-1")).thenReturn(Optional.of(shop));
    when(membership.hasAccess(any(), any())).thenReturn(true);

    ExtraOption gone = new ExtraOption();
    gone.setId("x");
    gone.setName("X");
    gone.setAvailable(false);
    ExtraGroup base = new ExtraGroup();
    base.setId("base");
    base.setName("Base");
    base.setRequired(true);
    base.setMin(1);
    base.setMax(1);
    base.setOptions(new ArrayList<>(List.of(gone)));
    MenuItem locked = dish("lk", "Locked");
    locked.setExtraGroupIds(List.of("base"));
    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setTitle("Mains");
    section.setItems(new ArrayList<>(List.of(locked, dish("ok", "Fine"))));
    ShopMenuResponse menu = new ShopMenuResponse();
    menu.setSections(new ArrayList<>(List.of(section)));
    menu.setExtraGroups(List.of(base));
    when(menuService.getShopMenu("shop-1", "u1")).thenReturn(menu);

    ShopSellCatalogService service =
        new ShopSellCatalogService(
            menuService, mock(InventoryService.class), shops, mock(ShopValidator.class), membership);
    SellCatalogResponse out = service.getSellCatalog("shop-1", "u1", null);

    List<MenuItem> items = out.getMenu().getSections().get(0).getItems();
    assertEquals(1, items.size());
    assertEquals("Fine", items.get(0).getName());
  }

  private static MenuItem dish(String id, String name) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(name);
    item.setAvailable(true);
    return item;
  }
}
