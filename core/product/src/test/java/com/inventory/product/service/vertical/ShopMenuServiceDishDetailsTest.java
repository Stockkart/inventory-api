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
import com.inventory.pluginengine.menu.FoodType;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Dish details on a menu item: a save from an older screen that does not send them keeps what is
 * stored, the new screen clears them with explicit markers, and a photo must be the shop's own.
 */
class ShopMenuServiceDishDetailsTest {

  private ShopMenuRepository shopMenuRepository;
  private InventoryRepository inventoryRepository;
  private ShopMenuService service;
  private final List<ShopMenuDocument> saved = new ArrayList<>();

  @BeforeEach
  void setUp() {
    shopMenuRepository = mock(ShopMenuRepository.class);
    ShopRepository shopRepository = mock(ShopRepository.class);
    inventoryRepository = mock(InventoryRepository.class);
    PluginRegistry pluginRegistry = mock(PluginRegistry.class);
    SchemaLoader schemaLoader = mock(SchemaLoader.class);
    ShopValidator shopValidator = mock(ShopValidator.class);
    UserShopMembershipService membershipService = mock(UserShopMembershipService.class);

    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(membershipService.hasAccess(any(), any())).thenReturn(true);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    MenuVerticalValidator noop = mock(MenuVerticalValidator.class);
    when(plugin.getMenuVerticalValidator()).thenReturn(Optional.of(noop));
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
            inventoryRepository,
            pluginRegistry,
            schemaLoader,
            shopValidator,
            membershipService,
            mock(ShopPermissions.class, invocation -> Boolean.TRUE));
  }

  @Test
  void descriptionIsTrimmedAndLongerThan300IsRefused() {
    storedMenu(1, List.of());
    MenuItem item = dish("d1");
    item.setDescription("  Crispy  ");
    save(1, item);
    assertEquals("Crispy", storedItem().getDescription());

    MenuItem tooLong = dish("d1");
    tooLong.setDescription("x".repeat(301));
    ValidationException ex = assertThrows(ValidationException.class, () -> save(2, tooLong));
    assertEquals("Description can be at most 300 characters", ex.getMessage());
  }

  @Test
  void aPhotoKeyFromAnotherShopIsRefused() {
    storedMenu(1, List.of());
    MenuItem item = dish("d1");
    item.setPhotoKey("shops/other/menu/dish-x.jpg");
    ValidationException ex = assertThrows(ValidationException.class, () -> save(1, item));
    assertEquals("Photo does not belong to this shop", ex.getMessage());
  }

  @Test
  void aPhotoKeyOutsideTheMenuFolderIsRefused() {
    storedMenu(1, List.of());
    MenuItem item = dish("d1");
    item.setPhotoKey("shops/shop-1/invoice/logo-x.png");
    ValidationException ex = assertThrows(ValidationException.class, () -> save(1, item));
    assertEquals("Photo does not belong to this shop", ex.getMessage());
  }

  @Test
  void aSaveWithoutTheNewFieldsKeepsWhatIsStored() {
    MenuItem stored = dish("d1");
    stored.setFoodType(FoodType.VEG);
    stored.setSpicy(true);
    stored.setDescription("x");
    stored.setPhotoKey("shops/shop-1/menu/dish-a.jpg");
    storedMenu(1, List.of(sectionWith(stored)));

    save(1, dish("d1"));

    MenuItem out = storedItem();
    assertEquals(FoodType.VEG, out.getFoodType());
    assertEquals(Boolean.TRUE, out.getSpicy());
    assertEquals("x", out.getDescription());
    assertEquals("shops/shop-1/menu/dish-a.jpg", out.getPhotoKey());
  }

  @Test
  void blankDescriptionClears() {
    MenuItem stored = dish("d1");
    stored.setDescription("x");
    storedMenu(1, List.of(sectionWith(stored)));
    MenuItem item = dish("d1");
    item.setDescription("");
    save(1, item);
    assertNull(storedItem().getDescription());
  }

  @Test
  void noneClearsTheFoodType() {
    MenuItem stored = dish("d1");
    stored.setFoodType(FoodType.VEG);
    storedMenu(1, List.of(sectionWith(stored)));
    MenuItem item = dish("d1");
    item.setFoodType(FoodType.NONE);
    save(1, item);
    assertNull(storedItem().getFoodType());

    storedMenu(2, List.of(sectionWith(storedItem())));
    save(2, dish("d1"));
    assertNull(storedItem().getFoodType());
  }

  @Test
  void emptyPhotoKeyClearsThePhoto() {
    MenuItem stored = dish("d1");
    stored.setPhotoKey("shops/shop-1/menu/dish-a.jpg");
    storedMenu(1, List.of(sectionWith(stored)));
    MenuItem item = dish("d1");
    item.setPhotoKey("");
    save(1, item);
    assertNull(storedItem().getPhotoKey());
  }

  @Test
  void foodTypeIsAllowedOnAPlacedStockItem() {
    storedMenu(1, List.of());
    MenuItem coke = direct("c1", "Coke", "inv-1");
    coke.setFoodType(FoodType.VEG);
    com.inventory.product.domain.model.Inventory lot = new com.inventory.product.domain.model.Inventory();
    lot.setId("inv-1");
    lot.setShopId("shop-1");
    when(inventoryRepository.findById("inv-1")).thenReturn(Optional.of(lot));
    save(1, coke);
    assertEquals(FoodType.VEG, storedItem().getFoodType());
  }

  private ShopMenuResponse save(int revision, MenuItem item) {
    return service.upsertShopMenu("shop-1", "u1", request(revision, List.of(sectionWith(item))));
  }

  private MenuItem storedItem() {
    return saved.get(saved.size() - 1).getSections().get(0).getItems().get(0);
  }

  private static MenuItem dish(String id) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName("Chips");
    item.setSellMode(MenuSellMode.menu);
    item.setSellingPrice(java.math.BigDecimal.TEN);
    item.setAvailable(true);
    return item;
  }

  private void storedMenu(int revision, List<MenuSection> sections) {
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setId("menu-1");
    doc.setShopId("shop-1");
    doc.setVerticalId("cafe");
    doc.setRevision(revision);
    doc.setSections(new ArrayList<>(sections));
    when(shopMenuRepository.findByShopIdAndVerticalId("shop-1", "cafe"))
        .thenReturn(Optional.of(doc));
  }

  private static UpsertShopMenuRequest request(Integer revision, List<MenuSection> sections) {
    UpsertShopMenuRequest req = new UpsertShopMenuRequest();
    req.setRevision(revision);
    req.setSections(new ArrayList<>(sections));
    return req;
  }

  private static MenuSection sectionWith(MenuItem... items) {
    MenuSection s = new MenuSection();
    s.setId("bev");
    s.setTitle("Beverages");
    s.setItems(new ArrayList<>(List.of(items)));
    return s;
  }

  private static MenuItem direct(String id, String name, String inventoryId) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(name);
    item.setSellMode(MenuSellMode.direct);
    item.setInventoryId(inventoryId);
    return item;
  }
}
