package com.inventory.pluginengine.integration;

import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.MenuItem;
import java.util.Map;

/**
 * Everything a cart build needs from the shop's menu, read once: its dishes, its extra groups and
 * whether its prices already contain GST.
 */
public record CartMenu(
    Map<String, MenuItem> itemsById,
    Map<String, ExtraGroup> groupsById,
    boolean pricesIncludeGst) {}
