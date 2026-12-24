package com.inventory.app.menu;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plugins.cafe.CafeMenuVerticalValidator;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.UpsertShopMenuRequest;
import com.inventory.product.service.vertical.SchemaLoader;
import com.inventory.product.service.vertical.ShopMenuService;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The menu save with the real cafe validator (the service tests beside it use a fake one): what an
 * older Menu screen sends has to be merged with the stored extras before the validator looks.
 */
class ShopMenuSaveWithRealValidatorTest {

  private ShopMenuRepository shopMenuRepository;
  private ShopMenuService service;
  private final List<ShopMenuDocument> saved = new ArrayList<>();

  @BeforeEach
  void setUp() {
    shopMenuRepository = mock(ShopMenuRepository.class);
    ShopRepository shopRepository = mock(ShopRepository.class);
    PluginRegistry pluginRegistry = mock(PluginRegistry.class);
    UserShopMembershipService membershipService = mock(UserShopMembershipService.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(membershipService.hasAccess(any(), any())).thenReturn(true);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    when(plugin.getMenuVerticalValidator()).thenReturn(Optional.of(new CafeMenuVerticalValidator()));
    when(pluginRegistry.find("cafe")).thenReturn(Optional.of(plugin));
    when(shopMenuRepository.save(any()))
        .thenAnswer(
            i -> {
              saved.add(i.getArgument(0));
              return i.getArgument(0);
            });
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
    stored();
  }

  /** Today's live Menu page sends each dish's extras but no groups. */
  @Test
  void aScreenThatSendsDishExtrasButNoGroupsStillSaves() {
    assertDoesNotThrow(() -> save(null, List.of("crust")));

    assertEquals(1, saved.get(0).getExtraGroups().size());
    assertEquals(
        List.of("crust"), saved.get(0).getSections().get(0).getItems().get(0).getExtraGroupIds());
  }

  /** Clearing every group while a dish does not send its extras would leave the dish pointing at nothing. */
  @Test
  void clearingGroupsWhileADishKeepsItsOwnExtrasIsRefused() {
    ValidationException ex =
        assertThrows(ValidationException.class, () -> save(List.of(), null));

    assertTrue(ex.getMessage().contains("crust"), ex.getMessage());
    assertTrue(saved.isEmpty());
  }

  private void save(List<ExtraGroup> groups, List<String> dishGroupIds) {
    UpsertShopMenuRequest req = new UpsertShopMenuRequest();
    req.setRevision(1);
    req.setSections(new ArrayList<>(List.of(section(dish(dishGroupIds)))));
    req.setExtraGroups(groups == null ? null : new ArrayList<>(groups));
    service.upsertShopMenu("shop-1", "u1", req);
  }

  private void stored() {
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setId("menu-1");
    doc.setShopId("shop-1");
    doc.setVerticalId("cafe");
    doc.setRevision(1);
    doc.setSections(new ArrayList<>(List.of(section(dish(List.of("crust"))))));
    doc.setExtraGroups(new ArrayList<>(List.of(crust())));
    when(shopMenuRepository.findByShopIdAndVerticalId("shop-1", "cafe"))
        .thenReturn(Optional.of(doc));
  }

  private static MenuSection section(MenuItem item) {
    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setTitle("Pizzas");
    section.setItems(new ArrayList<>(List.of(item)));
    return section;
  }

  private static MenuItem dish(List<String> groupIds) {
    MenuItem item = new MenuItem();
    item.setId("d1");
    item.setName("Pizza");
    item.setSellMode(MenuSellMode.menu);
    item.setSellingPrice(BigDecimal.TEN);
    item.setAvailable(true);
    item.setExtraGroupIds(groupIds == null ? null : new ArrayList<>(groupIds));
    return item;
  }

  private static ExtraGroup crust() {
    ExtraOption thin = new ExtraOption();
    thin.setId("thin");
    thin.setName("Thin");
    thin.setPrice(BigDecimal.ZERO);
    ExtraGroup group = new ExtraGroup();
    group.setId("crust");
    group.setName("Crust");
    group.setRequired(true);
    group.setMin(1);
    group.setMax(1);
    group.setOptions(new ArrayList<>(List.of(thin)));
    return group;
  }
}
