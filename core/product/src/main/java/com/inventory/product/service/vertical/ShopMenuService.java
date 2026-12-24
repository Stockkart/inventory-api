package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraGroups;
import com.inventory.pluginengine.menu.FoodType;
import com.inventory.pluginengine.menu.MenuDirectLinks;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuRates;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.pluginengine.menu.MenuVerticalValidator;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.pluginengine.schema.VerticalSchema;
import com.inventory.product.branding.BrandingAssetKeys;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@Slf4j
public class ShopMenuService {

  private static final int MAX_DESCRIPTION = 300;

  private final ShopMenuRepository shopMenuRepository;
  private final ShopRepository shopRepository;
  private final InventoryRepository inventoryRepository;
  private final PluginRegistry pluginRegistry;
  private final SchemaLoader schemaLoader;
  private final ShopValidator shopValidator;
  private final UserShopMembershipService membershipService;
  private final ShopPermissions permissions;

  public ShopMenuService(
      ShopMenuRepository shopMenuRepository,
      ShopRepository shopRepository,
      InventoryRepository inventoryRepository,
      @Lazy PluginRegistry pluginRegistry,
      SchemaLoader schemaLoader,
      ShopValidator shopValidator,
      UserShopMembershipService membershipService,
      ShopPermissions permissions) {
    this.shopMenuRepository = shopMenuRepository;
    this.shopRepository = shopRepository;
    this.inventoryRepository = inventoryRepository;
    this.pluginRegistry = pluginRegistry;
    this.schemaLoader = schemaLoader;
    this.shopValidator = shopValidator;
    this.membershipService = membershipService;
    this.permissions = permissions;
  }

  @Transactional(readOnly = true)
  public ShopMenuResponse getShopMenu(String shopId, String userId) {
    Shop shop = loadShopWithAccess(shopId, userId);
    return shopMenuRepository
        .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
        .map(this::toResponse)
        .orElseGet(() -> emptyMenuResponse(shop));
  }

  @Transactional
  public ShopMenuResponse upsertShopMenu(
      String shopId, String userId, UpsertShopMenuRequest request) {
    if (request == null) {
      throw new ValidationException("Menu request is required");
    }
    Shop shop = loadShopWithAccess(shopId, userId);
    // Prices, dishes and photos: owner, manager or admin. A cashier marks a dish sold out through
    // ShopMenuAvailabilityService, which changes that one flag and nothing else.
    if (!permissions.hasManagerAccess(shopId, userId)) {
      throw new BaseException(
          ErrorCode.ACCESS_DENIED,
          "Only the owner or a manager can change the menu. You can still mark a dish available"
              + " or sold out.");
    }
    VerticalSchema schema =
        schemaLoader.load(shop.getVerticalId(), shop.getPluginVersion());

    ShopMenu menuPayload = new ShopMenu();
    menuPayload.setShopId(shopId);
    menuPayload.setVerticalId(shop.getVerticalId());
    menuPayload.setSections(normalizeSections(request.getSections()));
    menuPayload.setExtraGroups(ExtraGroups.normalize(request.getExtraGroups()));

    ShopMenuDocument existing =
        shopMenuRepository
            .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
            .orElse(null);

    // A save that names no revision could be from a screen that never read the stored menu, and
    // would silently overwrite whatever another admin saved — including a stock lot they placed.
    if (existing != null && request.getRevision() == null) {
      throw new ValidationException("Menu revision missing — reload the menu and try again");
    }

    // Before validation, so the validator sees the document as it will be stored.
    applyExtras(menuPayload, existing);
    resolveMenuValidator(shop.getVerticalId()).validate(menuPayload, schema, shopId);
    validateDirectInventoryLinks(shopId, menuPayload, existing);
    applyDishDetails(shopId, menuPayload, existing);

    if (existing != null
        && request.getRevision() != null
        && existing.getRevision() != null
        && !request.getRevision().equals(existing.getRevision())) {
      throw new ValidationException(
          "Menu revision conflict — reload the menu and try again (expected revision "
              + existing.getRevision()
              + ")");
    }

    ShopMenuDocument doc = existing != null ? existing : new ShopMenuDocument();
    if (doc.getId() == null) {
      doc.setId(UUID.randomUUID().toString());
      doc.setShopId(shopId);
      doc.setVerticalId(shop.getVerticalId());
      doc.setPluginVersion(shop.getPluginVersion());
      doc.setRevision(0);
    }
    doc.setSections(menuPayload.getSections());
    doc.setExtraGroups(menuPayload.getExtraGroups());
    if (request.getMenuPricesIncludeGst() != null) {
      doc.setMenuPricesIncludeGst(request.getMenuPricesIncludeGst());
    }
    doc.setRevision((doc.getRevision() != null ? doc.getRevision() : 0) + 1);
    doc.setUpdatedAt(Instant.now());
    doc.setUpdatedBy(userId);

    ShopMenuDocument saved = shopMenuRepository.save(doc);
    log.info(
        "Saved shop menu for shop={} vertical={} revision={}",
        shopId,
        shop.getVerticalId(),
        saved.getRevision());
    return toResponse(saved);
  }

  @Transactional(readOnly = true)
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

  private Shop loadShopWithAccess(String shopId, String userId) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    Shop shop =
        shopRepository
            .findById(shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Shop", "shopId", shopId));
    if (!StringUtils.hasText(shop.getVerticalId())) {
      throw new ValidationException("Shop has no vertical configured");
    }
    return shop;
  }

  private MenuVerticalValidator resolveMenuValidator(String verticalId) {
    return pluginRegistry
        .find(verticalId)
        .flatMap(VerticalPlugin::getMenuVerticalValidator)
        .orElseThrow(
            () ->
                new ValidationException(
                    "Menu management is not supported for vertical: " + verticalId));
  }

  private void validateDirectInventoryLinks(
      String shopId, ShopMenu menu, ShopMenuDocument existing) {
    if (menu.getSections() == null) {
      return;
    }
    // Links the stored menu already has. A lot deleted since it was placed must not make the whole
    // menu unsaveable; only a link new in this save has to point at a lot that exists.
    Set<String> alreadyLinked = new HashSet<>();
    if (existing != null && existing.getSections() != null) {
      for (MenuSection stored : existing.getSections()) {
        if (stored == null || stored.getItems() == null) {
          continue;
        }
        for (MenuItem item : stored.getItems()) {
          if (MenuDirectLinks.isDirect(item) && StringUtils.hasText(item.getInventoryId())) {
            alreadyLinked.add(item.getInventoryId().trim());
          }
        }
      }
    }
    for (MenuSection section : menu.getSections()) {
      if (section == null || section.getItems() == null) {
        continue;
      }
      for (MenuItem item : section.getItems()) {
        if (item == null || item.getSellMode() != MenuSellMode.direct) {
          continue;
        }
        if (!StringUtils.hasText(item.getInventoryId())) {
          continue;
        }
        String inventoryId = item.getInventoryId().trim();
        var lot = inventoryRepository.findById(inventoryId);
        boolean inThisShop = lot.filter(inv -> shopId.equals(inv.getShopId())).isPresent();
        boolean deletedButStored = lot.isEmpty() && alreadyLinked.contains(inventoryId);
        if (!inThisShop && !deletedButStored) {
          throw new ValidationException(
              "Menu item \""
                  + item.getName()
                  + "\" links to inventory that does not exist in this shop: "
                  + inventoryId);
        }
      }
    }
  }

  /**
   * Keeps the stored dish details an older screen did not send, turns the clear markers into
   * null, and checks what is left: a trimmed description of at most 300 characters and a photo in
   * the shop's own menu folder.
   */
  private static void applyDishDetails(String shopId, ShopMenu payload, ShopMenuDocument existing) {
    Map<String, MenuItem> stored = new HashMap<>();
    if (existing != null) {
      for (MenuSection section : orEmpty(existing.getSections())) {
        for (MenuItem item : orEmpty(section.getItems())) {
          if (item != null && item.getId() != null) {
            stored.put(item.getId(), item);
          }
        }
      }
    }
    for (MenuSection section : orEmpty(payload.getSections())) {
      for (MenuItem item : orEmpty(section.getItems())) {
        if (item == null) {
          continue;
        }
        MenuItem before = stored.get(item.getId());
        if (before != null) {
          if (item.getFoodType() == null) {
            item.setFoodType(before.getFoodType());
          }
          if (item.getSpicy() == null) {
            item.setSpicy(before.getSpicy());
          }
          if (item.getDescription() == null) {
            item.setDescription(before.getDescription());
          }
          if (item.getPhotoKey() == null) {
            item.setPhotoKey(before.getPhotoKey());
          }
        }
        if (item.getFoodType() == FoodType.NONE) {
          item.setFoodType(null);
        }
        String description = item.getDescription() == null ? "" : item.getDescription().trim();
        if (description.length() > MAX_DESCRIPTION) {
          throw new ValidationException("Description can be at most 300 characters");
        }
        item.setDescription(description.isEmpty() ? null : description);
        if (!StringUtils.hasText(item.getPhotoKey())) {
          item.setPhotoKey(null);
        } else if (!BrandingAssetKeys.isMenuPhotoOf(item.getPhotoKey(), shopId)) {
          throw new ValidationException("Photo does not belong to this shop");
        }
      }
    }
  }

  /**
   * A save that sends no {@code extraGroups} (an older screen) keeps the stored groups, and a dish
   * that sends no {@code extraGroupIds} keeps its own; only an explicit empty list clears. Runs
   * before validation so the validator sees the document as it will be stored.
   */
  private static void applyExtras(ShopMenu payload, ShopMenuDocument existing) {
    if (payload.getExtraGroups() == null && existing != null) {
      payload.setExtraGroups(existing.getExtraGroups());
    }
    if (existing == null) {
      return;
    }
    Map<String, MenuItem> stored = new HashMap<>();
    for (MenuSection section : orEmpty(existing.getSections())) {
      for (MenuItem item : orEmpty(section.getItems())) {
        if (item != null && item.getId() != null) {
          stored.put(item.getId(), item);
        }
      }
    }
    for (MenuSection section : orEmpty(payload.getSections())) {
      for (MenuItem item : orEmpty(section.getItems())) {
        if (item != null && item.getExtraGroupIds() == null) {
          MenuItem before = stored.get(item.getId());
          if (before != null) {
            item.setExtraGroupIds(before.getExtraGroupIds());
          }
        }
      }
    }
  }

  private static <T> List<T> orEmpty(List<T> list) {
    return list == null ? List.of() : list;
  }

  private static List<MenuSection> normalizeSections(List<MenuSection> sections) {
    if (sections == null) {
      return List.of();
    }
    List<MenuSection> out = new ArrayList<>();
    for (MenuSection section : sections) {
      if (section == null) {
        continue;
      }
      if (!StringUtils.hasText(section.getId())) {
        section.setId(UUID.randomUUID().toString());
      }
      if (section.getItems() != null) {
        for (MenuItem item : section.getItems()) {
          if (item == null) {
            continue;
          }
          if (!StringUtils.hasText(item.getId())) {
            item.setId(UUID.randomUUID().toString());
          }
          // Clears any price a client sent on a placed stock lot; the lot owns price and tax.
          MenuDirectLinks.normalize(item);
          if (!MenuDirectLinks.isDirect(item)) {
            // Freezes a slug onto each new portion and drops a sellingPrice the portions replaced.
            // Before validation, so the validator sees the document as it will be stored.
            MenuRates.normalize(item);
          }
        }
      }
      out.add(section);
    }
    return out;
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

  private ShopMenuResponse emptyMenuResponse(Shop shop) {
    ShopMenuResponse response = new ShopMenuResponse();
    response.setShopId(shop.getShopId());
    response.setVerticalId(shop.getVerticalId());
    response.setPluginVersion(shop.getPluginVersion());
    response.setRevision(0);
    response.setSections(List.of());
    return response;
  }

  private ShopMenuResponse toResponse(ShopMenuDocument doc) {
    ShopMenuResponse response = new ShopMenuResponse();
    response.setId(doc.getId());
    response.setShopId(doc.getShopId());
    response.setVerticalId(doc.getVerticalId());
    response.setPluginVersion(doc.getPluginVersion());
    response.setRevision(doc.getRevision());
    response.setSections(doc.getSections() != null ? doc.getSections() : List.of());
    response.setExtraGroups(doc.getExtraGroups());
    response.setMenuPricesIncludeGst(!Boolean.FALSE.equals(doc.getMenuPricesIncludeGst()));
    response.setUpdatedAt(doc.getUpdatedAt());
    response.setUpdatedBy(doc.getUpdatedBy());
    return response;
  }
}
