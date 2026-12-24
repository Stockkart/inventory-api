package com.inventory.plugins.cafe;

import static org.mockito.Mockito.when;

import com.inventory.pluginengine.integration.CartMenu;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.MenuItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Stubs the one menu read a cart build makes. */
final class CartMenus {

  private CartMenus() {}

  static void stub(ShopMenuLookup lookup, String shopId, MenuItem... items) {
    stub(lookup, shopId, true, List.of(), items);
  }

  static void stub(
      ShopMenuLookup lookup,
      String shopId,
      boolean pricesIncludeGst,
      List<ExtraGroup> groups,
      MenuItem... items) {
    Map<String, MenuItem> byId = new LinkedHashMap<>();
    for (MenuItem item : items) {
      byId.put(item.getId(), item);
    }
    Map<String, ExtraGroup> groupsById = new LinkedHashMap<>();
    for (ExtraGroup group : groups) {
      groupsById.put(group.getId(), group);
    }
    when(lookup.menuForCart(shopId))
        .thenReturn(Optional.of(new CartMenu(byId, groupsById, pricesIncludeGst)));
  }
}
