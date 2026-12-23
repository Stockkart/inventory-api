package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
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
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Extra groups beside the sections: kept when a screen does not send them, ids frozen once. */
class ShopMenuServiceExtrasTest {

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
    when(plugin.getMenuVerticalValidator())
        .thenReturn(Optional.of(mock(MenuVerticalValidator.class)));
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
  }

  @Test
  void saveWithoutExtraGroupsKeepsStored() {
    stored(List.of(group("crust", "Crust"), group("top", "Toppings")), dish("d1", List.of("crust")));

    ShopMenuResponse out = save(null, dish("d1", null));

    assertEquals(2, savedDoc().getExtraGroups().size());
    assertEquals(2, out.getExtraGroups().size());
  }

  @Test
  void emptyListClears() {
    stored(List.of(group("crust", "Crust")), dish("d1", List.of()));

    save(List.of(), dish("d1", List.of()));

    assertTrue(savedDoc().getExtraGroups() == null || savedDoc().getExtraGroups().isEmpty());
  }

  @Test
  void itemWithoutExtraGroupIdsKeepsItsOwnAndEmptyClears() {
    stored(List.of(group("crust", "Crust")), dish("d1", List.of("crust")));

    save(null, dish("d1", null));
    assertEquals(List.of("crust"), savedItem().getExtraGroupIds());

    stored(List.of(group("crust", "Crust")), dish("d1", List.of("crust")));
    save(List.of(group("crust", "Crust")), dish("d1", List.of()));
    assertTrue(savedItem().getExtraGroupIds() == null || savedItem().getExtraGroupIds().isEmpty());
  }

  @Test
  void idsAreDerivedOnceAndFrozen() {
    stored(List.of(), dish("d1", null));
    ExtraGroup fresh = group(null, "Choose Crust");
    fresh.getOptions().get(0).setId(null);
    fresh.getOptions().get(0).setName("Thin Crust");
    ExtraGroup hindi = group(null, "परत");
    hindi.getOptions().get(0).setId(null);
    hindi.getOptions().get(0).setName("पतली");

    save(List.of(fresh, hindi), dish("d1", null));

    ExtraGroup first = savedDoc().getExtraGroups().get(0);
    assertEquals("choose-crust", first.getId());
    assertEquals("thin-crust", first.getOptions().get(0).getId());
    // letters are kept (matras are not letters, so the slug is shorter but still Devanagari)
    String hindiId = savedDoc().getExtraGroups().get(1).getId();
    assertTrue(hindiId.chars().anyMatch(c -> c >= 0x0900 && c <= 0x097F), hindiId);

    // rename keeps the id
    ExtraGroup renamed = group("choose-crust", "Pick a base");
    renamed.getOptions().get(0).setId("thin-crust");
    renamed.getOptions().get(0).setName("Slim");
    stored(savedDoc().getExtraGroups(), dish("d1", null));
    save(List.of(renamed), dish("d1", null));
    assertEquals("choose-crust", savedDoc().getExtraGroups().get(0).getId());
    assertEquals("thin-crust", savedDoc().getExtraGroups().get(0).getOptions().get(0).getId());
  }

  @Test
  void aCollisionGetsASuffix() {
    stored(List.of(), dish("d1", null));
    ExtraGroup a = group(null, "Crust");
    ExtraGroup b = group(null, "Crust");

    save(List.of(a, b), dish("d1", null));

    assertEquals("crust", savedDoc().getExtraGroups().get(0).getId());
    assertEquals("crust-2", savedDoc().getExtraGroups().get(1).getId());
  }

  @Test
  void priceMustBeZeroOrMore() {
    stored(List.of(), dish("d1", null));
    ExtraGroup bad = group("crust", "Crust");
    bad.getOptions().get(0).setPrice(new BigDecimal("-1"));

    ValidationException ex =
        assertThrows(ValidationException.class, () -> save(List.of(bad), dish("d1", null)));
    assertEquals("An extra's price cannot be negative", ex.getMessage());
  }

  // ---- helpers -----------------------------------------------------------------------------

  private ShopMenuResponse save(List<ExtraGroup> groups, MenuItem item) {
    UpsertShopMenuRequest req = new UpsertShopMenuRequest();
    req.setRevision(1);
    req.setSections(new ArrayList<>(List.of(section(item))));
    req.setExtraGroups(groups == null ? null : new ArrayList<>(groups));
    return service.upsertShopMenu("shop-1", "u1", req);
  }

  private void stored(List<ExtraGroup> groups, MenuItem item) {
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setId("menu-1");
    doc.setShopId("shop-1");
    doc.setVerticalId("cafe");
    doc.setRevision(1);
    doc.setSections(new ArrayList<>(List.of(section(item))));
    doc.setExtraGroups(new ArrayList<>(groups));
    when(shopMenuRepository.findByShopIdAndVerticalId("shop-1", "cafe"))
        .thenReturn(Optional.of(doc));
  }

  private ShopMenuDocument savedDoc() {
    return saved.get(saved.size() - 1);
  }

  private MenuItem savedItem() {
    return savedDoc().getSections().get(0).getItems().get(0);
  }

  private static MenuSection section(MenuItem item) {
    MenuSection s = new MenuSection();
    s.setId("s1");
    s.setTitle("Mains");
    s.setItems(new ArrayList<>(List.of(item)));
    return s;
  }

  private static MenuItem dish(String id, List<String> groupIds) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName("Pizza");
    item.setSellMode(MenuSellMode.menu);
    item.setSellingPrice(BigDecimal.TEN);
    item.setAvailable(true);
    item.setExtraGroupIds(groupIds == null ? null : new ArrayList<>(groupIds));
    return item;
  }

  private static ExtraGroup group(String id, String name) {
    ExtraOption option = new ExtraOption();
    option.setId("opt");
    option.setName("Option");
    option.setPrice(BigDecimal.ZERO);
    ExtraGroup group = new ExtraGroup();
    group.setId(id);
    group.setName(name);
    group.setMin(0);
    group.setMax(1);
    group.setOptions(new ArrayList<>(List.of(option)));
    return group;
  }
}
