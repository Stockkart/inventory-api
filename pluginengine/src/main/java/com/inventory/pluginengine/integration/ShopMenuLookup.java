package com.inventory.pluginengine.integration;

import com.inventory.pluginengine.menu.MenuItem;
import java.util.Optional;

public interface ShopMenuLookup {

  Optional<MenuItem> findMenuItem(String shopId, String menuItemId);

  /**
   * Whether the shop's menu prices already contain GST. True when the shop never chose, which is
   * how a menu line has always been billed (its MRP equals its price).
   */
  boolean menuPricesIncludeGst(String shopId);

  /** The direct (placed stock lot) menu item for this lot, if the shop's menu places it. */
  Optional<MenuItem> findDirectLink(String shopId, String inventoryId);
}
