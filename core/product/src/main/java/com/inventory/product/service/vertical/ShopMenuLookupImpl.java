package com.inventory.product.service.vertical;

import com.inventory.pluginengine.integration.CartMenu;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.MenuDirectLinks;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Read-only menu lookup for cart plugins. Uses repositories directly so cafe cart wiring does
 * not depend on {@link ShopMenuService} (which needs {@code PluginRegistry} and would cycle).
 */
@Component
public class ShopMenuLookupImpl implements ShopMenuLookup {

  private final ShopMenuRepository shopMenuRepository;
  private final ShopRepository shopRepository;

  public ShopMenuLookupImpl(
      ShopMenuRepository shopMenuRepository, ShopRepository shopRepository) {
    this.shopMenuRepository = shopMenuRepository;
    this.shopRepository = shopRepository;
  }

  @Override
  public Optional<MenuItem> findMenuItem(String shopId, String menuItemId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(menuItemId)) {
      return Optional.empty();
    }
    Shop shop = shopRepository.findById(shopId).orElse(null);
    if (shop == null || !StringUtils.hasText(shop.getVerticalId())) {
      return Optional.empty();
    }
    return shopMenuRepository
        .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
        .flatMap(doc -> findItemInSections(doc.getSections(), menuItemId.trim()));
  }

  @Override
  public Optional<CartMenu> menuForCart(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      return Optional.empty();
    }
    Shop shop = shopRepository.findById(shopId).orElse(null);
    if (shop == null || !StringUtils.hasText(shop.getVerticalId())) {
      return Optional.empty();
    }
    return shopMenuRepository
        .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
        .map(
            doc -> {
              Map<String, MenuItem> items = new LinkedHashMap<>();
              if (doc.getSections() != null) {
                for (MenuSection section : doc.getSections()) {
                  if (section == null || section.getItems() == null) {
                    continue;
                  }
                  for (MenuItem item : section.getItems()) {
                    if (item != null && item.getId() != null) {
                      items.putIfAbsent(item.getId(), item);
                    }
                  }
                }
              }
              Map<String, ExtraGroup> groups = new LinkedHashMap<>();
              if (doc.getExtraGroups() != null) {
                for (ExtraGroup group : doc.getExtraGroups()) {
                  if (group != null && group.getId() != null) {
                    groups.putIfAbsent(group.getId(), group);
                  }
                }
              }
              return new CartMenu(items, groups, !Boolean.FALSE.equals(doc.getMenuPricesIncludeGst()));
            });
  }

  @Override
  public boolean menuPricesIncludeGst(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      return true;
    }
    Shop shop = shopRepository.findById(shopId).orElse(null);
    if (shop == null || !StringUtils.hasText(shop.getVerticalId())) {
      return true;
    }
    return shopMenuRepository
        .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
        .map(doc -> !Boolean.FALSE.equals(doc.getMenuPricesIncludeGst()))
        .orElse(true);
  }

  @Override
  public Optional<MenuItem> findDirectLink(String shopId, String inventoryId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(inventoryId)) {
      return Optional.empty();
    }
    Shop shop = shopRepository.findById(shopId).orElse(null);
    if (shop == null || !StringUtils.hasText(shop.getVerticalId())) {
      return Optional.empty();
    }
    String wanted = inventoryId.trim();
    return shopMenuRepository
        .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
        .flatMap(
            doc ->
                doc.getSections() == null
                    ? Optional.empty()
                    : doc.getSections().stream()
                        .filter(section -> section != null && section.getItems() != null)
                        .flatMap(section -> section.getItems().stream())
                        .filter(
                            item ->
                                MenuDirectLinks.isDirect(item)
                                    && wanted.equals(item.getInventoryId()))
                        .findFirst());
  }

  private static Optional<MenuItem> findItemInSections(
      List<MenuSection> sections, String menuItemId) {
    if (sections == null) {
      return Optional.empty();
    }
    for (MenuSection section : sections) {
      if (section == null || section.getItems() == null) {
        continue;
      }
      for (MenuItem item : section.getItems()) {
        if (item != null && menuItemId.equals(item.getId())) {
          return Optional.of(item);
        }
      }
    }
    return Optional.empty();
  }
}
