package com.inventory.product.service.vertical;

import com.inventory.shopvoucher.api.ShopVouchers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Entitlements;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.FoodType;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.pluginengine.cart.CartLineContributor;
import com.inventory.pluginengine.cart.CartLineAmountCalculator;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.cart.CartSellMode;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.rest.dto.request.CafeQrQuoteRequest;
import com.inventory.product.rest.dto.response.CafeQrQuoteResponse;
import com.inventory.product.rest.dto.response.CafeQrMenuResponse;
import com.inventory.product.rest.dto.response.CafeQrOrderResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.QuotationService;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.bson.Document;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;

class CafeQrOrderServiceTest {

  private static final String SHOP = "shop-1";

  private CafeTableRepository tables;
  private CafeTableGroupRepository groups;
  private CafeTableOrderRepository orders;
  private CafeQrSettingsRepository settingsRepo;
  private ShopRepository shops;
  private ShopMenuRepository menus;
  private InventoryRepository inventory;
  private QuotationService quotations;
  private CafeStockHoldService holds;
  private CartContributorResolver contributors;
  private CartLineContributor contributor;
  private CartLineSnapshotMapper mapper;
  private CheckoutService checkout;
  private Entitlements entitlements;
  private CafeQrRateLimiter limiter;
  private MongoTemplate template;
  private ShopMenuLookup menuLookup;
  private ShopAssetStore assetStore;
  private CafeBestsellers bestsellers;
  private CafeTableOccupancy occupancy;
  private CafeTableClaim claim;
  private CustomerDirectory customers;
  private CafeQrOrderService service;
  private final ShopVouchers vouchers = mock(ShopVouchers.class);

  private CafeTable table;
  private CafeQrSettings settings;

  @BeforeEach
  void setUp() {
    tables = mock(CafeTableRepository.class);
    groups = mock(CafeTableGroupRepository.class);
    orders = mock(CafeTableOrderRepository.class);
    settingsRepo = mock(CafeQrSettingsRepository.class);
    shops = mock(ShopRepository.class);
    menus = mock(ShopMenuRepository.class);
    inventory = mock(InventoryRepository.class);
    quotations = mock(QuotationService.class);
    holds = mock(CafeStockHoldService.class);
    contributors = mock(CartContributorResolver.class);
    contributor = mock(CartLineContributor.class);
    mapper = mock(CartLineSnapshotMapper.class);
    checkout = mock(CheckoutService.class);
    entitlements = mock(Entitlements.class);
    limiter = mock(CafeQrRateLimiter.class);
    template = mock(MongoTemplate.class);
    menuLookup = mock(ShopMenuLookup.class);
    assetStore = mock(ShopAssetStore.class);
    bestsellers = mock(CafeBestsellers.class);
    when(bestsellers.forShop(anyString())).thenReturn(java.util.Set.of());
    occupancy = mock(CafeTableOccupancy.class);
    claim = mock(CafeTableClaim.class);
    customers = mock(CustomerDirectory.class);
    service =
        new CafeQrOrderService(
            tables, groups, orders, settingsRepo, shops, menus, inventory, quotations, holds,
            contributors, mapper, checkout, entitlements, limiter, template, menuLookup, assetStore, bestsellers,
            occupancy, claim, customers,
            new CafeTableSessionEnd(orders, template, claim, new CafeTablePrepaid(orders), holds, vouchers));

    ReflectionTestUtils.setField(service, "shopVouchers", vouchers);

    table = new CafeTable();
    table.setId("t1");
    table.setShopId(SHOP);
    table.setName("T1");
    table.setActive(true);
    table.setQrToken("tok");
    when(tables.findByQrToken("tok")).thenReturn(Optional.of(table));
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(table));
    settings = new CafeQrSettings();
    settings.setId(SHOP);
    settings.setEnabled(true);
    settings.setPaymentTiming(CafePaymentTiming.PAY_LAST);
    when(settingsRepo.findById(SHOP)).thenReturn(Optional.of(settings));
    when(groups.save(any(CafeTableGroup.class))).thenAnswer(i -> {
      CafeTableGroup g = i.getArgument(0);
      g.setId("g1");
      return g;
    });
    when(orders.insert(any(CafeTableOrder.class))).thenAnswer(i -> i.getArgument(0));
    when(template.findAndModify(any(), any(), any(), eq(org.bson.Document.class), anyString()))
        .thenReturn(new org.bson.Document("next", 7));
    when(holds.claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any())).thenReturn(true);
    MenuItem onMenu = new MenuItem();
    onMenu.setAvailable(true);
    when(menuLookup.findDirectLink(eq(SHOP), anyString())).thenReturn(Optional.of(onMenu));
    when(quotations.sellReservedBaseQuantitiesForLots(anyString(), any(), any())).thenReturn(Map.of());
    when(contributors.resolveContributor(SHOP)).thenReturn(Optional.of(contributor));
    doAnswer(i -> {
      var cart = i.getArgument(0, com.inventory.product.domain.model.Purchase.class);
      cart.setSubTotal(new BigDecimal("231"));
      cart.setTaxTotal(BigDecimal.ZERO);
      cart.setGrandTotal(new BigDecimal("231"));
      return null;
    }).when(checkout).applyCartTotals(any(), any(), any());
  }

  private static CafeQrPlaceOrderRequest order(String ref, int qty) {
    CafeQrPlaceOrderRequest r = new CafeQrPlaceOrderRequest();
    r.setName("Asha");
    r.setPhone("+91 98765 43210");
    CafeQrPlaceOrderRequest.Line l = new CafeQrPlaceOrderRequest.Line();
    l.setSellableRef(ref);
    l.setQuantity(qty);
    r.setLines(List.of(l));
    return r;
  }

  private void pricedAs(String stockRef, String name, int qty, String price) {
    CartLineSnapshot snap = CartLineSnapshot.builder().sellableRef(stockRef != null ? stockRef : "menu:m1")
        .sellMode(stockRef != null ? CartSellMode.SKU : CartSellMode.MENU).name(name).build();
    PurchaseItem item = new PurchaseItem();
    item.setName(name);
    item.setStockRef(stockRef);
    item.setBaseQuantity(qty);
    item.setPriceToRetail(new BigDecimal(price));
    when(contributor.buildLines(any(), any())).thenReturn(List.of(snap));
    when(mapper.toPurchaseItem(snap)).thenReturn(item);
  }

  private void lot(String id, int count) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setShopId(SHOP);
    lot.setName("Cake " + id);
    lot.setCurrentBaseCount(count);
    when(inventory.findByIdIn(any())).thenReturn(List.of(lot));
  }

  private static CafeTableGroup openGroup() {
    CafeTableGroup g = new CafeTableGroup();
    g.setId("g1");
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setGroupSecret("sec");
    g.setCustomerName("Asha");
    g.setCustomerPhone("9876543210");
    g.setStatus(CafeTableGroupStatus.OPEN);
    g.setBusinessDate(LocalDate.now(CafeHoldPolicy.BUSINESS_ZONE).toString());
    return g;
  }

  // ---- vouchers

  @Test
  void anOrderWithAVoucherCountsItsUseAgainstTheOrderAndKeepsItsTerms() {
    pricedAs(null, "Tea", 1, "231");
    when(vouchers.terms(SHOP, "TEA10", "9876543210"))
        .thenReturn(new ShopVouchers.Terms("TEA10", false, new BigDecimal("10"), null, null));
    CafeQrPlaceOrderRequest request = order("menu:m1", 1);
    request.setVoucherCode("TEA10");

    service.placeFirstOrder("tok", "key-12345678", request, "ip");

    ArgumentCaptor<CafeTableOrder> saved = ArgumentCaptor.forClass(CafeTableOrder.class);
    verify(orders).insert(saved.capture());
    assertEquals("TEA10", saved.getValue().getVoucher().getCode());
    verify(vouchers).redeem(SHOP, "TEA10", saved.getValue().getId(), "9876543210");
  }

  @Test
  void anOrderThatIsNotSavedGivesTheUseBack() {
    pricedAs(null, "Tea", 1, "231");
    when(vouchers.terms(SHOP, "TEA10", "9876543210"))
        .thenReturn(new ShopVouchers.Terms("TEA10", false, new BigDecimal("10"), null, null));
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new IllegalStateException("db"));
    CafeQrPlaceOrderRequest request = order("menu:m1", 1);
    request.setVoucherCode("TEA10");

    assertThrows(IllegalStateException.class,
        () -> service.placeFirstOrder("tok", "key-12345678", request, "ip"));

    verify(vouchers).release(anyString());
  }

  // ---- menu / availability

  @Test
  void anUnknownDisabledOrSwitchedOffTableAnswersTheSameNotFound() {
    when(tables.findByQrToken("nope")).thenReturn(Optional.empty());
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("nope", "ip")));
    table.setActive(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok", "ip")));
    table.setActive(true);
    settings.setEnabled(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok", "ip")));
    settings.setEnabled(true);
    org.mockito.Mockito.doThrow(new RuntimeException("plan")).when(entitlements).requireFeature(any(), any());
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok", "ip")));
  }

  @Test
  void menuShowsUpiOnlyWhenTheShopChoseTo() {
    Shop shop = new Shop();
    shop.setName("Cafe X");
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
    settings.setUpiId("shop@okaxis");
    settings.setShowUpi(false);
    CafeQrMenuResponse hidden = service.menu("tok", "ip");
    assertEquals("Cafe X", hidden.getShopName());
    assertEquals("T1", hidden.getTableName());
    assertTrue(hidden.getUpiId() == null);
    settings.setShowUpi(true);
    assertEquals("shop@okaxis", service.menu("tok", "ip").getUpiId());
  }

  @Test
  void theMenuCarriesTheDishDetails() {
    MenuItem chips = menuDish("m1", "Chips");
    chips.setFoodType(FoodType.VEG);
    chips.setSpicy(true);
    chips.setDescription("Crispy and salted");
    chips.setPhotoKey("shops/" + SHOP + "/menu/dish-abc.jpg");
    when(bestsellers.forShop(SHOP)).thenReturn(java.util.Set.of("m1"));
    menuWith(chips, menuDish("m2", "Tea"));

    CafeQrMenuResponse.Item shown = service.menu("tok", "ip").getSections().get(0).getItems().get(0);

    assertEquals("VEG", shown.getFoodType());
    assertTrue(shown.isSpicy());
    assertEquals("Crispy and salted", shown.getDescription());
    assertEquals("/api/public/cafe/t/tok/photos/dish-abc.jpg", shown.getPhotoUrl());
    assertTrue(shown.isBestseller());
    CafeQrMenuResponse.Item plain = service.menu("tok", "ip").getSections().get(0).getItems().get(1);
    assertFalse(plain.isBestseller());
    assertNull(plain.getFoodType());
    assertNull(plain.getPhotoUrl());
  }

  @Test
  void aPlacedStockItemCarriesItsFoodTypeButIsNeverABestseller() {
    MenuItem coke = new MenuItem();
    coke.setId("c1");
    coke.setName("Coke");
    coke.setSellMode(MenuSellMode.direct);
    coke.setInventoryId("lotC");
    coke.setAvailable(true);
    coke.setFoodType(FoodType.VEG);
    when(bestsellers.forShop(SHOP)).thenReturn(java.util.Set.of("c1"));
    menuWith(coke);
    lot("lotC", 5);

    CafeQrMenuResponse.Item shown = service.menu("tok", "ip").getSections().get(0).getItems().get(0);

    assertEquals("VEG", shown.getFoodType());
    assertFalse(shown.isBestseller());
  }

  private static MenuItem menuDish(String id, String name) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(name);
    item.setSellMode(MenuSellMode.menu);
    item.setSellingPrice(new BigDecimal("50"));
    item.setAvailable(true);
    return item;
  }

  private void menuWith(MenuItem... items) {
    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setTitle("Snacks");
    section.setItems(new ArrayList<>(List.of(items)));
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setSections(new ArrayList<>(List.of(section)));
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    when(menus.findByShopIdAndVerticalId(eq(SHOP), any())).thenReturn(Optional.of(doc));
  }

  // ---- extras on the guest menu

  private static ExtraOption extraOption(String id, String price, boolean available) {
    ExtraOption o = new ExtraOption();
    o.setId(id);
    o.setName(id);
    o.setPrice(new BigDecimal(price));
    o.setAvailable(available);
    return o;
  }

  private static ExtraGroup extraGroup(String id, boolean required, ExtraOption... options) {
    ExtraGroup g = new ExtraGroup();
    g.setId(id);
    g.setName(id);
    g.setRequired(required);
    g.setMin(required ? 1 : 0);
    g.setMax(1);
    g.setOptions(new ArrayList<>(List.of(options)));
    return g;
  }

  private void menuWithGroups(List<ExtraGroup> groups, MenuItem... items) {
    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setTitle("Snacks");
    section.setItems(new ArrayList<>(List.of(items)));
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setSections(new ArrayList<>(List.of(section)));
    doc.setExtraGroups(groups);
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    when(menus.findByShopIdAndVerticalId(eq(SHOP), any())).thenReturn(Optional.of(doc));
  }

  @Test
  void menuListsGroupsOnceAndItemsReferenceThem() {
    MenuItem pizza = menuDish("m1", "Pizza");
    pizza.setExtraGroupIds(List.of("crust", "top"));
    MenuItem pasta = menuDish("m2", "Pasta");
    pasta.setExtraGroupIds(List.of("crust"));
    menuWithGroups(
        List.of(
            extraGroup("crust", true, extraOption("thin", "0", true)),
            extraGroup("top", false, extraOption("paneer", "40", true)),
            extraGroup("unused", false, extraOption("x", "1", true))),
        pizza,
        pasta);

    CafeQrMenuResponse out = service.menu("tok", "ip");

    assertEquals(List.of("crust", "top"), out.getExtraGroups().stream().map(CafeQrMenuResponse.ExtraGroup::getId).toList());
    assertEquals(List.of("crust", "top"), out.getSections().get(0).getItems().get(0).getExtraGroupIds());
    assertEquals(List.of("crust"), out.getSections().get(0).getItems().get(1).getExtraGroupIds());
    CafeQrMenuResponse.ExtraOption paneer = out.getExtraGroups().get(1).getOptions().get(0);
    assertEquals(0, new BigDecimal("40").compareTo(paneer.getPrice()));
  }

  @Test
  void unavailableOptionsAreMarkedNotHidden() {
    MenuItem pizza = menuDish("m1", "Pizza");
    pizza.setExtraGroupIds(List.of("top"));
    menuWithGroups(
        List.of(extraGroup("top", false, extraOption("paneer", "40", true), extraOption("corn", "25", false))),
        pizza);

    List<CafeQrMenuResponse.ExtraOption> options = service.menu("tok", "ip").getExtraGroups().get(0).getOptions();

    assertEquals(2, options.size());
    assertTrue(options.get(0).isAvailable());
    assertFalse(options.get(1).isAvailable());
  }

  @Test
  void requiredGroupWithNoAvailableOptionMarksTheDishSoldOut() {
    MenuItem locked = menuDish("m1", "Locked");
    locked.setExtraGroupIds(List.of("base"));
    MenuItem fine = menuDish("m2", "Fine");
    fine.setExtraGroupIds(List.of("top"));
    menuWithGroups(
        List.of(
            extraGroup("base", true, extraOption("x", "0", false)),
            extraGroup("top", false, extraOption("corn", "25", false))),
        locked,
        fine);

    List<CafeQrMenuResponse.Item> items = service.menu("tok", "ip").getSections().get(0).getItems();

    assertTrue(items.get(0).isSoldOut());
    assertFalse(items.get(1).isSoldOut(), "an optional group never sells a dish out");
  }

  @Test
  void menuStillOneRead() {
    MenuItem pizza = menuDish("m1", "Pizza");
    pizza.setExtraGroupIds(List.of("crust"));
    menuWithGroups(List.of(extraGroup("crust", true, extraOption("thin", "0", true))), pizza);

    service.menu("tok", "ip");

    verify(menus, times(1)).findByShopIdAndVerticalId(eq(SHOP), any());
  }

  // ---- placing

  @Test
  void firstOrderIsPricedByTheShopAndOpensASession() {
    pricedAs(null, "Latte", 2, "100");
    CafeQrOrderResponse out = service.placeFirstOrder("tok", "key-1", order("menu:m1", 2), "1.1.1.1");
    assertNotNull(out.getGroupSecret());
    assertEquals(CafeTableOrderStatus.READY, out.getStatus(), "pay last: ready at once");
    assertEquals(0, new BigDecimal("231").compareTo(out.getAmount()));
    assertEquals(0, new BigDecimal("231").compareTo(out.getBalance()));
    assertEquals(7, out.getOrderNo());
    verify(limiter).check("t1", "1.1.1.1");
  }

  @Test
  void payFirstWaitsForPaymentAndHoldsForFiveMinutesOnly() {
    settings.setPaymentTiming(CafePaymentTiming.PAY_FIRST);
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    CafeQrOrderResponse out = service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "1.1.1.1");
    assertEquals(CafeTableOrderStatus.AWAITING_PAYMENT, out.getStatus());
    verify(holds).claim(eq(SHOP), eq("lotA"), anyString(), eq(1), eq(3), any(Instant.class));
  }

  @Test
  void payLastClaimsTheThirtyMinuteHoldDirectly() {
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    Instant before = Instant.now();
    service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "1.1.1.1");
    var at = org.mockito.ArgumentCaptor.forClass(Instant.class);
    verify(holds).claim(eq(SHOP), eq("lotA"), anyString(), eq(1), eq(3), at.capture());
    assertTrue(at.getValue().isAfter(before.plus(CafeHoldPolicy.PAY_LAST_UNTOUCHED).minusSeconds(5)));
  }

  @Test
  void aFailureAfterTheOrderIsSavedReleasesNoHolds() {
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    doAnswer(i -> { throw new IllegalStateException("boom"); }).when(checkout).applyCartTotals(any(), any(), any());
    assertThrows(IllegalStateException.class, () -> service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "ip"));
    verify(orders).insert(any(CafeTableOrder.class));
    verify(holds, never()).release(anyString(), anyString(), anyString());
  }

  @Test
  void aRetryThatLosesTheRaceToAnotherSessionsOrderIsRefused() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    pricedAs(null, "Latte", 1, "100");
    CafeTableOrder winner = new CafeTableOrder();
    winner.setGroupId("other-group");
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "k")).thenReturn(Optional.empty(), Optional.of(winner));
    assertEquals(ErrorCode.DUPLICATE_RESOURCE, code(() -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip")));
  }

  @Test
  void theMenuRequestIsRateLimitedPerTableAndIp() {
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    service.menu("tok", "9.9.9.9");
    verify(limiter).checkMenu("t1", "9.9.9.9");
  }

  @Test
  void aPhotoOfTheTablesShopIsServed() {
    StoredAsset stored = new StoredAsset(new byte[] {1}, "image/jpeg");
    when(assetStore.get("shops/" + SHOP + "/menu/dish-abc.jpg")).thenReturn(Optional.of(stored));

    assertEquals(stored, service.photo("tok", "dish-abc.jpg", "9.9.9.9"));
    verify(limiter).checkPhoto("t1", "9.9.9.9");
  }

  @Test
  void theTableAndShopChecksForPhotosAreKeptForAMinute() {
    when(assetStore.get(anyString())).thenReturn(Optional.of(new StoredAsset(new byte[] {1}, "image/jpeg")));

    service.photo("tok", "dish-a.jpg", "9.9.9.9");
    service.photo("tok", "dish-b.jpg", "9.9.9.9");

    verify(tables, times(1)).findByQrToken("tok");
    verify(limiter, times(2)).checkPhoto("t1", "9.9.9.9");
  }

  @Test
  void aFileNameWithPathPartsIsNotFound() {
    for (String file : List.of("../x.jpg", "dish-a/b.jpg", "logo-x.png", "dish-.jpg", "dish-a.gif")) {
      assertThrows(
          com.inventory.common.exception.ResourceNotFoundException.class,
          () -> service.photo("tok", file, "9.9.9.9"),
          file);
    }
  }

  @Test
  void anInactiveTableGetsNoPhoto() {
    table.setActive(false);
    assertThrows(BaseException.class, () -> service.photo("tok", "dish-abc.jpg", "9.9.9.9"));
  }

  @Test
  void eachLineCarriesItsServerComputedTotalAndThePayAmount() {
    pricedAs(null, "Latte", 2, "100");
    doAnswer(i -> {
      List<PurchaseItem> items = i.getArgument(1);
      items.get(0).setTotalAmount(new BigDecimal("210.00"));
      i.getArgument(0, com.inventory.product.domain.model.Purchase.class).setSubTotal(new BigDecimal("210"));
      return null;
    }).when(checkout).applyCartTotals(any(), any(), any());
    CafeQrOrderResponse out = service.placeFirstOrder("tok", "k", order("menu:m1", 2), "ip");
    assertEquals(0, new BigDecimal("210.00").compareTo(out.getLines().get(0).getLineTotal()));
    assertEquals(0, new BigDecimal("210").compareTo(out.getPayAmount()));
  }

  @Test
  void theClaimLimitIsPhysicalStockMinusWhatSellAlreadyReserves() {
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    when(quotations.sellReservedBaseQuantitiesForLots(anyString(), any(), any())).thenReturn(Map.of("lotA", 2));
    service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "1.1.1.1");
    verify(holds).claim(eq(SHOP), eq("lotA"), anyString(), eq(1), eq(1), any(Instant.class));
  }

  @Test
  void soldOutRefusesTheOrderReleasesEarlierLotsAndLeavesNoSession() {
    CartLineSnapshot a = CartLineSnapshot.builder().sellableRef("inventory:lotA").build();
    CartLineSnapshot b = CartLineSnapshot.builder().sellableRef("inventory:lotB").build();
    PurchaseItem ia = new PurchaseItem();
    ia.setStockRef("inventory:lotA");
    ia.setBaseQuantity(1);
    PurchaseItem ib = new PurchaseItem();
    ib.setStockRef("inventory:lotB");
    ib.setBaseQuantity(1);
    when(contributor.buildLines(any(), any())).thenReturn(List.of(a, b));
    when(mapper.toPurchaseItem(a)).thenReturn(ia);
    when(mapper.toPurchaseItem(b)).thenReturn(ib);
    Inventory la = new Inventory();
    la.setId("lotA");
    la.setShopId(SHOP);
    la.setCurrentBaseCount(5);
    Inventory lb = new Inventory();
    lb.setId("lotB");
    lb.setShopId(SHOP);
    lb.setName("Pie");
    lb.setCurrentBaseCount(0);
    when(inventory.findByIdIn(any())).thenReturn(List.of(la, lb));
    when(holds.claim(eq(SHOP), eq("lotB"), anyString(), anyInt(), anyInt(), any())).thenReturn(false);

    CafeQrPlaceOrderRequest req = order("inventory:lotA", 1);
    BaseException e = assertThrows(BaseException.class, () -> service.placeFirstOrder("tok", "key-1", req, "1.1.1.1"));
    assertEquals(ErrorCode.INSUFFICIENT_STOCK, e.getErrorCode());
    assertTrue(e.getMessage().contains("Pie"));
    verify(holds).release(eq(SHOP), eq("lotA"), anyString());
    verify(orders, never()).insert(any(CafeTableOrder.class));
    verify(groups).deleteById("g1");
  }

  @Test
  void aRepeatedKeyReturnsTheSameOrderAndClaimsNothing() {
    CafeTableOrder existing = new CafeTableOrder();
    existing.setId("o1");
    existing.setShopId(SHOP);
    existing.setTableId("t1");
    existing.setGroupId("g1");
    existing.setStatus(CafeTableOrderStatus.READY);
    existing.setOpensGroup(true);
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "key-1")).thenReturn(Optional.of(existing));
    when(groups.findById("g1")).thenReturn(Optional.of(openGroup()));
    CafeQrOrderResponse out = service.placeFirstOrder("tok", "key-1", order("menu:m1", 1), "1.1.1.1");
    assertEquals("o1", out.getId());
    assertEquals("sec", out.getGroupSecret());
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
    verify(limiter).check("t1", "1.1.1.1");
  }

  @Test
  void aKeyFromSomeonesReorderNeverHandsOutTheirSessionSecret() {
    CafeTableOrder reorder = new CafeTableOrder();
    reorder.setTableId("t1");
    reorder.setGroupId("g1");
    reorder.setOpensGroup(false);
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "key-1")).thenReturn(Optional.of(reorder));
    when(groups.findById("g1")).thenReturn(Optional.of(openGroup()));
    assertEquals(ErrorCode.DUPLICATE_RESOURCE, code(() -> service.placeFirstOrder("tok", "key-1", order("menu:m1", 1), "ip")));
  }

  @Test
  void aKeyUsedForAnotherTableIsRefused() {
    CafeTableOrder existing = new CafeTableOrder();
    existing.setTableId("other");
    existing.setGroupId("g1");
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "key-1")).thenReturn(Optional.of(existing));
    when(groups.findById("g1")).thenReturn(Optional.of(openGroup()));
    assertEquals(ErrorCode.DUPLICATE_RESOURCE, code(() -> service.placeFirstOrder("tok", "key-1", order("menu:m1", 1), "ip")));
  }

  @Test
  void aMissingKeyBadPhoneBlankNameAndBadQuantitiesAreRefused() {
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", null, order("menu:m1", 1), "ip"));
    CafeQrPlaceOrderRequest bad = order("menu:m1", 1);
    bad.setPhone("12345");
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", bad, "ip"));
    CafeQrPlaceOrderRequest noName = order("menu:m1", 1);
    noName.setName("  ");
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", noName, "ip"));
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("menu:m1", 0), "ip"));
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("menu:m1", 21), "ip"));
    CafeQrPlaceOrderRequest empty = order("menu:m1", 1);
    empty.setLines(List.of());
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", empty, "ip"));
  }

  @Test
  void phoneNumbersAreNormalisedToTenDigits() {
    assertEquals("9876543210", CafeQrOrderService.cleanPhone("+91 98765-43210"));
    assertEquals("9876543210", CafeQrOrderService.cleanPhone("09876543210"));
    assertThrows(ValidationException.class, () -> CafeQrOrderService.cleanPhone("5876543210"));
  }

  @Test
  void tooManyOpenOrdersOnATableAreRefusedBeforeAnyClaim() {
    when(template.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(CafeTableOrder.class))).thenReturn(10L);
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("menu:m1", 1), "ip"));
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
  }

  @Test
  void aSessionWithThreeOpenOrdersCannotAddAFourth() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    when(template.count(any(org.springframework.data.mongodb.core.query.Query.class), eq(CafeTableOrder.class))).thenReturn(3L);
    assertThrows(ValidationException.class, () -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip"));
  }

  @Test
  void aDisabledTableOrASwitchedOffShopRefusesALaterOrderToo() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    table.setActive(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.placeOrder("sec", "k2", order("menu:m1", 1), "ip")));
    table.setActive(true);
    settings.setEnabled(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.placeOrder("sec", "k2", order("menu:m1", 1), "ip")));
  }

  @Test
  void aLaterOrderUsesTheSessionsNameAndPhone() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    pricedAs(null, "Latte", 1, "100");
    CafeQrPlaceOrderRequest req = order("menu:m1", 1);
    req.setName(null);
    req.setPhone(null);
    CafeQrOrderResponse out = service.placeOrder("sec", "k2", req, "ip");
    assertEquals(CafeTableOrderStatus.READY, out.getStatus());
    assertEquals(null, out.getGroupSecret());
  }

  @Test
  void aLotThatIsNotOnTheMenuOrNotAvailableCannotBeOrderedByItsId() {
    when(menuLookup.findDirectLink(SHOP, "hidden")).thenReturn(Optional.empty());
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("inventory:hidden", 1), "ip"));
    MenuItem off = new MenuItem();
    off.setAvailable(false);
    when(menuLookup.findDirectLink(SHOP, "off")).thenReturn(Optional.of(off));
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("inventory:off", 1), "ip"));
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
  }

  @Test
  void anUnpaidOrderPastItsFiveMinutesNoLongerCountsAgainstTheCaps() {
    pricedAs(null, "Latte", 1, "100");
    service.placeFirstOrder("tok", "k", order("menu:m1", 1), "ip");
    var q = org.mockito.ArgumentCaptor.forClass(org.springframework.data.mongodb.core.query.Query.class);
    verify(template, org.mockito.Mockito.atLeastOnce()).count(q.capture(), eq(CafeTableOrder.class));
    String json = q.getValue().getQueryObject().toString();
    assertTrue(json.contains("AWAITING_PAYMENT") && json.contains("createdAt"), json);
    assertTrue(json.contains("CUSTOMER_SAYS_PAID") && json.contains("paidClaimedAt"), "I've paid expires too: " + json);
    assertTrue(json.contains("READY") && json.contains("payments.0"), "pay-last expires; a cashier write keeps: " + json);
  }

  @Test
  void controlCharactersAreStrippedFromNameAndNote() {
    assertEquals("Asha K", CafeQrOrderService.cleanName("Asha\u001b\u0007 K"));
  }

  @Test
  void aStockShortfallDoesNotTellTheGuestHowManyAreLeft() {
    when(contributor.buildLines(any(), any()))
        .thenThrow(new com.inventory.common.exception.InsufficientStockException("Insufficient stock for: Cake", null, 2, 5));
    BaseException e = assertThrows(BaseException.class, () -> service.placeFirstOrder("tok", "k", order("menu:m1", 5), "ip"));
    assertEquals(ErrorCode.INSUFFICIENT_STOCK, e.getErrorCode());
    assertEquals("Insufficient stock for: Cake", e.getMessage());
  }

  // ---- session

  @Test
  void closedYesterdayOrUnknownSessionsAnswerGone() {
    assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.listOrders(null)));
    assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.listOrders("zzz")));
    CafeTableGroup closed = openGroup();
    closed.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findByGroupSecret("closed")).thenReturn(Optional.of(closed));
    assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.listOrders("closed")));
    CafeTableGroup old = openGroup();
    old.setBusinessDate("2020-01-01");
    when(groups.findByGroupSecret("old")).thenReturn(Optional.of(old));
    assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.listOrders("old")));
  }

  @Test
  void aSessionSeesOnlyItsOwnOrders() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    when(orders.findByGroupIdOrderByCreatedAtAsc("g1")).thenReturn(List.of());
    assertTrue(service.listOrders("sec").isEmpty());
    verify(orders).findByGroupIdOrderByCreatedAtAsc("g1");
  }

  @Test
  void paidClaimMovesAwaitingPaymentToCustomerSaysPaidAndReclaimsTheStock() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.AWAITING_PAYMENT);
    PurchaseItem item = new PurchaseItem();
    item.setStockRef("inventory:lotA");
    item.setBaseQuantity(1);
    o.setItems(List.of(item));
    when(orders.findByIdAndGroupId("o1", "g1")).thenReturn(Optional.of(o));
    CafeTableOrder after = new CafeTableOrder();
    after.setId("o1");
    after.setShopId(SHOP);
    after.setGroupId("g1");
    after.setStatus(CafeTableOrderStatus.CUSTOMER_SAYS_PAID);
    after.setItems(List.of(item));
    when(template.findAndModify(any(), any(), any(), eq(CafeTableOrder.class))).thenReturn(after);
    lot("lotA", 3);
    assertEquals(CafeTableOrderStatus.CUSTOMER_SAYS_PAID, service.paidClaim("sec", "o1").getStatus());
    verify(holds).claim(eq(SHOP), eq("lotA"), eq("o1"), eq(1), eq(3), any(Instant.class));
  }

  @Test
  void paidClaimAfterTheStockWentFailsSoldOutButKeepsThePaidFlagForTheCashier() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    PurchaseItem item = new PurchaseItem();
    item.setStockRef("inventory:lotA");
    item.setBaseQuantity(1);
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.AWAITING_PAYMENT);
    o.setItems(List.of(item));
    when(orders.findByIdAndGroupId("o1", "g1")).thenReturn(Optional.of(o));
    when(template.findAndModify(any(), any(), any(), eq(CafeTableOrder.class))).thenReturn(o);
    lot("lotA", 0);
    when(holds.claim(eq(SHOP), eq("lotA"), eq("o1"), anyInt(), anyInt(), any())).thenReturn(false);
    assertEquals(ErrorCode.INSUFFICIENT_STOCK, code(() -> service.paidClaim("sec", "o1")));
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq(CafeTableOrder.class));
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    assertEquals(true, set.get("soldOut"));
    assertFalse(set.containsKey("status"), "the paid flag stays");
  }

  @Test
  void paidClaimOnAnOrderAlreadyPastPaymentJustReportsIt() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.READY);
    when(orders.findByIdAndGroupId("o1", "g1")).thenReturn(Optional.of(o));
    when(orders.findById("o1")).thenReturn(Optional.of(o));
    when(template.findAndModify(any(), any(), any(), eq(CafeTableOrder.class))).thenReturn(null);
    assertEquals(CafeTableOrderStatus.READY, service.paidClaim("sec", "o1").getStatus());
  }

  @Test
  void paidIsPaymentsMinusRefunds() {
    CafeTableOrder o = new CafeTableOrder();
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("300"));
    CafeTableOrder.Refund r = new CafeTableOrder.Refund();
    r.setAmount(new BigDecimal("40"));
    o.setPayments(List.of(p));
    o.setRefunds(List.of(r));
    assertEquals(0, new BigDecimal("260").compareTo(CafeQrOrderService.paidOf(o)));
    assertFalse(CafeQrOrderService.paidOf(new CafeTableOrder()).signum() != 0);
  }

  private static ErrorCode code(Runnable r) {
    return assertThrows(BaseException.class, r::run).getErrorCode();
  }

  // ------------------------------------------------------------------ quote

  private static CafeQrQuoteRequest quoteOf(String ref, int qty) {
    CafeQrQuoteRequest r = new CafeQrQuoteRequest();
    r.setSellableRef(ref);
    r.setQuantity(qty);
    return r;
  }

  private void quotedAs(String name, String unit, String total) {
    CartLineSnapshot snap = CartLineSnapshot.builder().sellableRef("menu:m1").sellMode(CartSellMode.MENU).name(name).build();
    PurchaseItem item = new PurchaseItem();
    item.setName(name);
    item.setBaseQuantity(2);
    item.setPriceToRetail(new BigDecimal(unit));
    item.setTotalAmount(new BigDecimal(total));
    item.setExtras(
        List.of(
            new PurchaseItem.Extra("crust", "Crust", "thin", "Thin crust", BigDecimal.ZERO),
            new PurchaseItem.Extra("top", "Toppings", "paneer", "Paneer", new BigDecimal("40"))));
    when(contributor.buildLines(any(), any())).thenReturn(List.of(snap));
    when(mapper.toPurchaseItem(snap)).thenReturn(item);
  }

  @Test
  void quoteReturnsTheApiComputedLine() {
    quotedAs("Pizza", "240", "480");

    CafeQrQuoteResponse out = service.quote("tok", quoteOf("menu:m1@~crust=thin~top=paneer", 2), "1.2.3.4");

    assertEquals("Pizza", out.getName());
    assertEquals(0, new BigDecimal("240").compareTo(out.getUnitPrice()));
    assertEquals(0, new BigDecimal("480").compareTo(out.getLineTotal()));
    assertEquals(List.of("Thin crust", "Paneer"), out.getExtras().stream().map(CafeQrQuoteResponse.Extra::getName).toList());
    assertEquals(0, new BigDecimal("40").compareTo(out.getExtras().get(1).getPrice()));
  }

  /** Prices a GST-exclusive dish as the cafe contributor does, with the real bill arithmetic behind it. */
  private void pricedExclusiveOfGst(String unit, int qty, String halfGst) {
    BigDecimal price = new BigDecimal(unit);
    BigDecimal quantity = BigDecimal.valueOf(qty);
    CartLineSnapshot snap =
        CartLineSnapshot.builder()
            .sellableRef("menu:m1")
            .sellMode(CartSellMode.MENU)
            .name("Pizza")
            .quantity(quantity)
            .baseQuantity(qty)
            .priceIncludesGst(false)
            .maximumRetailPrice(price)
            .priceToRetail(price)
            .cgst(halfGst)
            .sgst(halfGst)
            .totalAmount(CartLineAmountCalculator.lineTotal(price, null, quantity, halfGst, halfGst, false))
            .build();
    CartLineSnapshotMapper realMapper = new CartLineSnapshotMapper(mock(PurchaseMapper.class));
    when(contributor.buildLines(any(), any())).thenReturn(List.of(snap));
    when(mapper.toPurchaseItem(snap)).thenAnswer(i -> realMapper.toPurchaseItem(snap));
    CheckoutService bill = new CheckoutService();
    ReflectionTestUtils.setField(bill, "purchaseMapper", mock(PurchaseMapper.class));
    doAnswer(i -> {
      bill.applyCartTotals(i.getArgument(0, Purchase.class), i.getArgument(1), i.getArgument(2));
      return null;
    }).when(checkout).applyCartTotals(any(), any(), any());
  }

  @Test
  void quoteIsTheOrderLinesFigureWhereRoundingEachGstHeadWouldAddAPaisa() {
    // 475 + 2.5% + 2.5% is 498.75; each half rounded first (11.875 -> 11.88) makes 498.76.
    pricedExclusiveOfGst("475", 1, "2.5");

    BigDecimal quoted = service.quote("tok", quoteOf("menu:m1", 1), "1.2.3.4").getLineTotal();
    BigDecimal ordered =
        service.placeFirstOrder("tok", "k", order("menu:m1", 1), "1.2.3.4").getLines().get(0).getLineTotal();

    assertEquals(new BigDecimal("498.75"), ordered);
    assertEquals(ordered, quoted);
  }

  @Test
  void quoteEqualsTheOrderLineAcrossPricesAndQuantities() {
    for (String unit : List.of("0.10", "33.33", "99.50", "158.35", "237.50")) {
      for (int qty = 1; qty <= 3; qty++) {
        for (String halfGst : List.of("0", "2.5", "9")) {
          pricedExclusiveOfGst(unit, qty, halfGst);
          assertEquals(
              service.placeFirstOrder("tok", "k", order("menu:m1", qty), "1.2.3.4").getLines().get(0).getLineTotal(),
              service.quote("tok", quoteOf("menu:m1", qty), "1.2.3.4").getLineTotal(),
              unit + " x " + qty + " at 2 x " + halfGst + "%");
        }
      }
    }
  }

  @Test
  void quoteReadsTheMenuOnceAndWritesNothing() {
    quotedAs("Pizza", "240", "480");

    service.quote("tok", quoteOf("menu:m1@~crust=thin", 1), "1.2.3.4");

    verify(contributor, times(1)).buildLines(any(), any());
    verify(menuLookup, never()).findMenuItem(anyString(), anyString());
    verify(menus, never()).findByShopIdAndVerticalId(anyString(), anyString());
    verify(orders, never()).insert(any(CafeTableOrder.class));
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
  }

  @Test
  void quoteRefusesWhatTheContributorRefuses() {
    when(contributor.buildLines(any(), any())).thenThrow(new ValidationException("Corn is not available"));

    ValidationException refused =
        assertThrows(ValidationException.class, () -> service.quote("tok", quoteOf("menu:m1@~top=corn", 1), "1.2.3.4"));
    assertEquals("Corn is not available", refused.getMessage());
  }

  @Test
  void quoteForAnInactiveTableIsRefusedLikeTheMenu() {
    table.setActive(false);

    BaseException menuRefused = assertThrows(BaseException.class, () -> service.menu("tok", "1.2.3.4"));
    BaseException quoteRefused =
        assertThrows(BaseException.class, () -> service.quote("tok", quoteOf("menu:m1", 1), "1.2.3.4"));
    assertEquals(menuRefused.getMessage(), quoteRefused.getMessage());
  }

  @Test
  void quoteIsRateLimitedPerTableAndIp() {
    quotedAs("Pizza", "240", "480");

    service.quote("tok", quoteOf("menu:m1", 1), "1.2.3.4");

    verify(limiter).checkQuote("t1", "1.2.3.4");
  }

  @Test
  void quoteQuantityIsBounded() {
    assertThrows(ValidationException.class, () -> service.quote("tok", quoteOf("menu:m1", 0), "1.2.3.4"));
  }

  @Test
  void orderResponseListsExtrasUnderTheLine() {
    PurchaseItem item = new PurchaseItem();
    item.setName("Pizza");
    item.setBaseQuantity(1);
    item.setPriceToRetail(new BigDecimal("240"));
    item.setExtras(
        List.of(
            new PurchaseItem.Extra("crust", "Crust", "thin", "Thin crust", BigDecimal.ZERO),
            new PurchaseItem.Extra("top", "Toppings", "paneer", "Paneer", new BigDecimal("40"))));
    CafeTableOrder order = new CafeTableOrder();
    order.setId("o1");
    order.setShopId(SHOP);
    order.setStatus(CafeTableOrderStatus.READY);
    order.setItems(List.of(item));

    CafeQrOrderResponse out = service.toResponse(order);

    List<CafeQrOrderResponse.Extra> extras = out.getLines().get(0).getExtras();
    assertEquals(List.of("Thin crust", "Paneer"), extras.stream().map(CafeQrOrderResponse.Extra::getName).toList());
    assertEquals(0, new BigDecimal("40").compareTo(extras.get(1).getPrice()));
  }

  // ---- order type

  @Test
  void aFirstOrderKeepsWhatTheGuestChoseAndDefaultsToDineIn() {
    pricedAs(null, "Latte", 1, "100");
    CafeQrPlaceOrderRequest takeAway = order("menu:m1", 1);
    takeAway.setOrderType(CafeOrderType.TAKE_AWAY);

    service.placeFirstOrder("tok", "k1", takeAway, "ip");
    service.placeFirstOrder("tok", "k2", order("menu:m1", 1), "ip");

    assertEquals(List.of(CafeOrderType.TAKE_AWAY, CafeOrderType.DINE_IN), insertedTypes());
  }

  @Test
  void aLaterOrderKeepsItsOwnChoiceToo() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    pricedAs(null, "Latte", 1, "100");
    CafeQrPlaceOrderRequest takeAway = order("menu:m1", 1);
    takeAway.setOrderType(CafeOrderType.TAKE_AWAY);

    service.placeOrder("sec", "k1", takeAway, "ip");
    service.placeOrder("sec", "k2", order("menu:m1", 1), "ip");

    assertEquals(List.of(CafeOrderType.TAKE_AWAY, CafeOrderType.DINE_IN), insertedTypes());
  }

  private List<CafeOrderType> insertedTypes() {
    var saved = org.mockito.ArgumentCaptor.forClass(CafeTableOrder.class);
    verify(orders, times(2)).insert(saved.capture());
    return saved.getAllValues().stream().map(CafeTableOrder::getOrderType).toList();
  }

  // ---- one customer per table

  private static final String ASHA = "9876543210";

  /** Saved sessions keep the id they were given, so a claim can be matched to its session. */
  private void oneCustomerPerTable(Session... holding) {
    settings.setMultipleCustomersPerTable(false);
    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of(holding));
    when(groups.save(any(CafeTableGroup.class))).thenAnswer(i -> i.getArgument(0));
    when(template.findAndModify(any(Query.class), any(Update.class), any(), eq(CafeTableGroup.class)))
        .thenReturn(openGroup());
    pricedAs(null, "Latte", 1, "100");
  }

  private static CafeTableGroup sessionOf(String name, String phone) {
    CafeTableGroup g = openGroup();
    g.setCustomerName(name);
    g.setCustomerPhone(phone);
    return g;
  }

  private static Purchase bill(String customerId) {
    Purchase bill = new Purchase();
    bill.setId("b1");
    bill.setShopId(SHOP);
    bill.setStatus(PurchaseStatus.CREATED);
    bill.setCustomerId(customerId);
    return bill;
  }

  private CafeQrOrderResponse firstOrder() {
    return service.placeFirstOrder("tok", "key-1", order("menu:m1", 1), "ip");
  }

  private Document joinedWith() {
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).findAndModify(any(Query.class), update.capture(), any(), eq(CafeTableGroup.class));
    return update.getValue().getUpdateObject();
  }

  private CafeTableOrder inserted() {
    ArgumentCaptor<CafeTableOrder> saved = ArgumentCaptor.forClass(CafeTableOrder.class);
    verify(orders).insert(saved.capture());
    return saved.getValue();
  }

  @Test
  void freeTableOpensASession() {
    oneCustomerPerTable();
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);

    CafeQrOrderResponse out = firstOrder();

    ArgumentCaptor<String> claimedFor = ArgumentCaptor.forClass(String.class);
    verify(claim).tryClaim(eq(table), claimedFor.capture(), any());
    ArgumentCaptor<CafeTableGroup> opened = ArgumentCaptor.forClass(CafeTableGroup.class);
    verify(groups).save(opened.capture());
    assertEquals(claimedFor.getValue(), opened.getValue().getId());
    assertEquals(claimedFor.getValue(), inserted().getGroupId());
    assertEquals(opened.getValue().getGroupSecret(), out.getGroupSecret());
  }

  @Test
  void sameMobileJoinsTheHoldingSession() {
    oneCustomerPerTable(new Session(sessionOf("Asha", "+91 98765-43210"), null, List.of()));

    assertEquals("sec", firstOrder().getGroupSecret());

    assertEquals("g1", inserted().getGroupId());
    assertTrue(inserted().isOpensGroup());
    verify(groups, never()).save(any());
    // Refreshed against a Delivered tap; the mock says no, and the join goes on.
    verify(claim).tryClaim(eq(table), eq("g1"), any());
  }

  @Test
  void mobileOnTheBillsCustomerJoins() {
    oneCustomerPerTable(new Session(sessionOf(null, null), bill("c1"), List.of()));
    when(customers.findContact(SHOP, "c1"))
        .thenReturn(Optional.of(new CustomerDirectory.Contact("c1", "098765 43210")));

    assertEquals("sec", firstOrder().getGroupSecret());

    Document set = joinedWith().get("$set", Document.class);
    assertEquals("Asha", set.get("customerName"));
    assertEquals(ASHA, set.get("customerPhone"));
    verify(template, never()).updateFirst(any(), any(Update.class), eq(Purchase.class));
  }

  @Test
  void joiningPutsTheGuestOnABillWithoutACustomer() {
    // The General Customer is what the counter puts on a bill with nobody named; the directory hides it.
    oneCustomerPerTable(new Session(sessionOf("Asha", ASHA), bill("general"), List.of()));
    when(customers.findByPhone(SHOP, ASHA)).thenReturn(Optional.of(new CustomerDirectory.Match("c9", "Asha")));

    firstOrder();

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(query.capture(), update.capture(), eq(Purchase.class));
    assertEquals("b1", query.getValue().getQueryObject().get("_id"));
    assertEquals("general", query.getValue().getQueryObject().get("customerId"));
    Document set = update.getValue().getUpdateObject().get("$set", Document.class);
    assertEquals("c9", set.get("customerId"));
    assertEquals("Asha", set.get("customerName"));
  }

  @Test
  void aGuestTheShopDoesNotKnowIsOnlyNamedOnTheBillNeverMadeACustomer() {
    oneCustomerPerTable(new Session(sessionOf("Asha", ASHA), bill("general"), List.of()));
    when(customers.findByPhone(SHOP, ASHA)).thenReturn(Optional.empty());

    firstOrder();

    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(), update.capture(), eq(Purchase.class));
    Document set = update.getValue().getUpdateObject().get("$set", Document.class);
    assertEquals("Asha", set.get("customerName"));
    assertFalse(set.containsKey("customerId"));
    verify(customers, never()).findOrCreate(any(), any(), any());
  }

  @Test
  void aVoucherIsCountedAgainstTheNumberTheGuestTypedWhenJoiningAndReordering() {
    oneCustomerPerTable(new Session(sessionOf("Ravi", "9000000001"), bill("c1"), List.of()));
    when(customers.findContact(SHOP, "c1"))
        .thenReturn(Optional.of(new CustomerDirectory.Contact("c1", ASHA)));
    when(template.findAndModify(any(Query.class), any(Update.class), any(), eq(CafeTableGroup.class)))
        .thenReturn(sessionOf("Ravi", "9000000001"));
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(sessionOf("Ravi", "9000000001")));
    when(vouchers.terms(SHOP, "TEA10", ASHA))
        .thenReturn(new ShopVouchers.Terms("TEA10", false, new BigDecimal("10"), null, null));
    CafeQrPlaceOrderRequest request = order("menu:m1", 1);
    request.setVoucherCode("TEA10");

    service.placeFirstOrder("tok", "k1", request, "ip");
    service.placeOrder("sec", "k2", request, "ip");

    verify(vouchers, times(2)).redeem(eq(SHOP), eq("TEA10"), anyString(), eq(ASHA));
  }

  @Test
  void aBillThatCannotBeNamedDoesNotFailTheSavedOrder() {
    oneCustomerPerTable(new Session(sessionOf("Asha", ASHA), bill(null), List.of()));
    when(customers.findByPhone(anyString(), any())).thenThrow(new IllegalStateException("db"));

    assertEquals("sec", firstOrder().getGroupSecret());
  }

  @Test
  void joiningAHandClosedSessionReopensIt() {
    CafeTableGroup closed = sessionOf("Asha", ASHA);
    closed.setStatus(CafeTableGroupStatus.CLOSED);
    closed.setBusinessDate("2020-01-01");
    oneCustomerPerTable(new Session(closed, bill("c1"), List.of()));

    firstOrder();

    Document update = joinedWith();
    Document set = update.get("$set", Document.class);
    assertEquals(CafeTableGroupStatus.OPEN, set.get("status"));
    assertEquals(CafeHoldPolicy.today().toString(), set.get("businessDate"));
    assertTrue(update.get("$unset", Document.class).containsKey("closedReason"));
    assertFalse(set.containsKey("customerName"), "a name already there is kept");
  }

  /** Paid and still eating (cafe-dine-in-ux G1): the table is theirs, but their paid session takes no order. */
  @Test
  void theSameGuestAtAPaidTableWithFoodOutIsToldTheTableIsTaken() {
    CafeTableGroup paidGroup = sessionOf("Asha", ASHA);
    paidGroup.setStatus(CafeTableGroupStatus.CLOSED);
    paidGroup.setClosedReason(CafeTableSessionEnd.SETTLED);
    Purchase paid = bill("c1");
    paid.setStatus(PurchaseStatus.COMPLETED);
    paid.setSoldAt(Instant.now());
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setQuantity(1);
    CafeKotPunch round = new CafeKotPunch();
    round.setIdempotencyKey("k1");
    round.setDeltas(List.of(d));
    paid.setCafeKotPunches(List.of(round));
    oneCustomerPerTable(new Session(paidGroup, paid, List.of()));

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN, code(this::firstOrder));
    verify(orders, never()).insert(any(CafeTableOrder.class));
    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(), eq(CafeTableGroup.class));
  }

  @Test
  void aCounterBillWithNoPhoneRefuses() {
    oneCustomerPerTable(new Session(sessionOf(null, null), bill("general"), List.of()));

    BaseException e = assertThrows(BaseException.class, this::firstOrder);

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN, e.getErrorCode());
    assertEquals("This table is already taken. Please ask the staff.", e.getMessage());
  }

  @Test
  void anotherMobileIsRefusedBeforeStockOrVoucher() {
    oneCustomerPerTable(new Session(sessionOf("Ravi", "9000000001"), null, List.of()));
    CafeQrPlaceOrderRequest request = order("inventory:lotA", 1);
    request.setVoucherCode("TEA10");

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN, code(() -> service.placeFirstOrder("tok", "k", request, "ip")));

    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
    verifyNoInteractions(vouchers, claim);
    verify(groups, never()).save(any());
  }

  @Test
  void aFailedJoinNeverDeletesTheSession() {
    oneCustomerPerTable(new Session(sessionOf("Asha", ASHA), null, List.of()));
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, this::firstOrder);

    verify(groups, never()).deleteById(anyString());
    verify(claim, never()).release(anyString(), anyString());
    verify(claim, never()).releaseUnjoined(anyString(), anyString(), any());
  }

  @Test
  void aRetriedJoinReturnsTheSameOrderAndSecret() {
    oneCustomerPerTable(new Session(sessionOf("Asha", ASHA), null, List.of()));
    CafeQrOrderResponse first = firstOrder();
    CafeTableOrder joined = inserted();
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "key-1")).thenReturn(Optional.of(joined));
    when(groups.findById("g1")).thenReturn(Optional.of(openGroup()));

    CafeQrOrderResponse again = firstOrder();

    assertEquals(first.getId(), again.getId());
    assertEquals("sec", again.getGroupSecret());
    verify(orders, times(1)).insert(any(CafeTableOrder.class));
  }

  @Test
  void aFailedFirstOrderReleasesTheClaim() {
    oneCustomerPerTable();
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);
    when(claim.releaseUnjoined(eq("t1"), anyString(), any())).thenReturn(true);
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, this::firstOrder);

    ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Instant> at = ArgumentCaptor.forClass(Instant.class);
    verify(claim).tryClaim(eq(table), id.capture(), at.capture());
    verify(claim).releaseUnjoined("t1", id.getValue(), at.getValue());
    verify(groups).deleteById(id.getValue());
  }

  @Test
  void anItemRefusedWhilePricingReleasesTheClaimToo() {
    oneCustomerPerTable();
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);

    assertThrows(ValidationException.class,
        () -> service.placeFirstOrder("tok", "k", order("menu:m1", 0), "ip"));

    verify(claim).releaseUnjoined(eq("t1"), anyString(), any());
  }

  @Test
  void aFailedFirstOrderLeavesASessionSomeoneJoinedMeanwhile() {
    oneCustomerPerTable();
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);
    when(claim.releaseUnjoined(eq("t1"), anyString(), any())).thenReturn(false);
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, this::firstOrder);

    verify(groups, never()).deleteById(anyString());
  }

  @Test
  void reorderIsRefusedWhenAnotherCustomerTookTheFreedTable() {
    CafeTableGroup other = sessionOf("Ravi", "9000000001");
    other.setId("g2");
    oneCustomerPerTable(new Session(other, null, List.of()));
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN,
        code(() -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip")));

    verify(orders, never()).insert(any(CafeTableOrder.class));
  }

  @Test
  void reorderIsAcceptedWhileItsSessionHoldsTheTable() {
    CafeTableGroup other = sessionOf("Ravi", "9000000001");
    other.setId("g2");
    oneCustomerPerTable(
        new Session(other, null, List.of()), new Session(openGroup(), null, List.of()));
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));

    service.placeOrder("sec", "k", order("menu:m1", 1), "ip");

    assertEquals("g1", inserted().getGroupId());
    verify(claim).tryClaim(eq(table), eq("g1"), any());
  }

  @Test
  void reorderTakesAFreedTableAgainOrIsRefusedIfItLosesTheClaim() {
    oneCustomerPerTable();
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    when(claim.tryClaim(eq(table), eq("g1"), any())).thenReturn(false, true);

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN,
        code(() -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip")));
    service.placeOrder("sec", "k", order("menu:m1", 1), "ip");

    assertEquals("g1", inserted().getGroupId());
  }

  @Test
  void aFailedReorderLeavesItsClaim() {
    oneCustomerPerTable();
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    when(claim.tryClaim(eq(table), eq("g1"), any())).thenReturn(true);
    when(orders.insert(any(CafeTableOrder.class))).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class,
        () -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip"));

    verify(claim, never()).release(anyString(), anyString());
    verify(claim, never()).releaseUnjoined(anyString(), anyString(), any());
  }

  @Test
  void aClaimWithNoSessionYetAsksToTryAgain() {
    oneCustomerPerTable();
    when(claim.awaitSession("t1")).thenThrow(CafeTableClaim.beingOpened());

    BaseException e = assertThrows(BaseException.class, this::firstOrder);

    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, e.getErrorCode());
    assertEquals("This table is being opened. Try again.", e.getMessage());
    verify(groups, never()).save(any());
  }

  @Test
  void aClaimedSessionIsJoinedByItsOwnGuestOnly() {
    oneCustomerPerTable();
    when(claim.awaitSession("t1")).thenReturn(sessionOf("Ravi", "9000000001"), openGroup());
    when(claim.renew(eq("t1"), eq("g1"), any())).thenReturn(true);

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN, code(this::firstOrder));
    verify(claim, never()).renew(anyString(), anyString(), any());

    assertEquals("sec", firstOrder().getGroupSecret());
    assertEquals("g1", inserted().getGroupId());
  }

  @Test
  void aClaimedSessionRemovedMeanwhileOrAlreadyEndedIsNotJoined() {
    oneCustomerPerTable();
    CafeTableGroup ended = openGroup();
    ended.setStatus(CafeTableGroupStatus.CLOSED);
    when(claim.awaitSession("t1")).thenReturn(ended, openGroup());

    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, code(this::firstOrder));
    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, code(this::firstOrder));

    verify(orders, never()).insert(any(CafeTableOrder.class));
  }

  @Test
  void settingOnBehavesAsBefore() {
    pricedAs(null, "Latte", 1, "100");
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));

    firstOrder();
    service.placeOrder("sec", "k2", order("menu:m1", 1), "ip");

    verify(groups).save(any(CafeTableGroup.class));
    verifyNoInteractions(occupancy, claim, customers);
  }

  @Test
  void menuSaysTableTaken() {
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    when(occupancy.holding(SHOP, "t1"))
        .thenReturn(List.of(new Session(openGroup(), null, List.of())));
    assertFalse(service.menu("tok", "ip").isTableTaken(), "setting on");

    settings.setMultipleCustomersPerTable(false);
    assertTrue(service.menu("tok", "ip").isTableTaken());

    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of());
    assertFalse(service.menu("tok", "ip").isTableTaken());
  }

  // ---- a session that has ended

  /** The session's bill as the API reads it: only its status. */
  private void sessionBillIs(PurchaseStatus status) {
    Purchase bill = new Purchase();
    bill.setId("b1");
    bill.setStatus(status);
    when(template.findOne(any(Query.class), eq(Purchase.class))).thenReturn(bill);
  }

  @Test
  void aSecretOfASettledSessionIsGone() {
    // Settled before this release, or its tidy-up failed: the group still reads OPEN.
    CafeTableGroup group = openGroup();
    group.setPurchaseId("b1");
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(group));

    sessionBillIs(PurchaseStatus.PENDING);
    assertTrue(service.listOrders("sec").isEmpty());

    for (PurchaseStatus ended : List.of(PurchaseStatus.COMPLETED, PurchaseStatus.CANCELLED)) {
      sessionBillIs(ended);
      assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.listOrders("sec")));
      assertEquals(
          ErrorCode.CAFE_GROUP_CLOSED,
          code(() -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip")));
    }
    verify(orders, never()).insert(any(CafeTableOrder.class));
  }

  @Test
  void anOrderRacingSettlementIsRejectedAndItsStockReleased() {
    CafeTableGroup asRead = openGroup();
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(asRead));
    CafeTableGroup settled = openGroup();
    settled.setPurchaseId("b1");
    when(groups.findById("g1")).thenReturn(Optional.of(settled));
    sessionBillIs(PurchaseStatus.COMPLETED);
    pricedAs("inventory:lotA", "Cake", 1, "100");
    lot("lotA", 5);
    when(vouchers.terms(SHOP, "TEA10", "9876543210"))
        .thenReturn(new ShopVouchers.Terms("TEA10", false, new BigDecimal("10"), null, null));
    CafeQrPlaceOrderRequest request = order("inventory:lotA", 1);
    request.setVoucherCode("TEA10");

    assertEquals(
        ErrorCode.CAFE_GROUP_CLOSED, code(() -> service.placeOrder("sec", "k", request, "ip")));

    CafeTableOrder rejected = inserted();
    assertEquals(CafeTableOrderStatus.REJECTED, rejected.getStatus());
    verify(orders).save(rejected);
    verify(holds).release(SHOP, "lotA", rejected.getId());
    verify(vouchers).release(rejected.getId());
    verify(claim).release("t1", "g1");
  }

  @Test
  void anOrderAMergeAlreadyMovedStandsAndIsNotAskedForAgain() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableGroup merged = openGroup();
    merged.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findById("g1")).thenReturn(Optional.of(merged));
    CafeTableGroup target = openGroup();
    target.setId("g2");
    when(groups.findById("g2")).thenReturn(Optional.of(target));
    CafeTableOrder moved = new CafeTableOrder();
    moved.setGroupId("g2");
    when(orders.findById(anyString())).thenReturn(Optional.of(moved));
    pricedAs("menu:m1", "Tea", 1, "20");

    service.placeOrder("sec", "k", order("menu:m1", 1), "ip");

    assertNotEquals(CafeTableOrderStatus.REJECTED, inserted().getStatus());
    verify(orders, never()).save(any());
    verify(claim, never()).release(anyString(), anyString());
  }

  @Test
  void anOrderMovedToASessionThatHasEndedTooIsRejectedThere() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableGroup merged = openGroup();
    merged.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findById("g1")).thenReturn(Optional.of(merged));
    CafeTableGroup target = openGroup();
    target.setId("g2");
    target.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findById("g2")).thenReturn(Optional.of(target));
    CafeTableOrder moved = new CafeTableOrder();
    moved.setGroupId("g2");
    moved.setStatus(CafeTableOrderStatus.READY);
    when(orders.findById(anyString())).thenReturn(Optional.of(moved));
    pricedAs("menu:m1", "Tea", 1, "20");

    assertEquals(
        ErrorCode.CAFE_GROUP_CLOSED,
        code(() -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip")));

    verify(orders).save(moved);
    assertEquals(CafeTableOrderStatus.REJECTED, moved.getStatus());
    verify(claim).release("t1", "g2");
  }

  @Test
  void aFirstOrderThatJoinedASessionBeingSettledIsRejectedToo() {
    CafeTableGroup held = sessionOf("Asha", ASHA);
    oneCustomerPerTable(new Session(held, null, List.of()));
    CafeTableGroup closed = openGroup();
    closed.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findById("g1")).thenReturn(Optional.of(closed));

    assertEquals(ErrorCode.CAFE_GROUP_CLOSED, code(this::firstOrder));

    assertEquals(CafeTableOrderStatus.REJECTED, inserted().getStatus());
    verify(claim).release("t1", "g1");
    verify(groups, never()).deleteById(anyString());
  }

  // ---------------------------------------------------------------- Shop QR (cafe Shop QR)

  private QuotationCreateOrchestrator shopQrWithToken(String token) {
    table.setShopQr(true);
    QuotationCreateOrchestrator tokens = mock(QuotationCreateOrchestrator.class);
    when(tokens.allocateTokenForNewQuotation(SHOP, "cafe")).thenReturn(Optional.ofNullable(token));
    ReflectionTestUtils.setField(service, "tokens", tokens);
    return tokens;
  }

  @Test
  void aShopQrGuestGetsATokenAndTheOrderReadsTokenNotATable() {
    shopQrWithToken("12");
    pricedAs(null, "Latte", 1, "100");

    CafeQrOrderResponse out = firstOrder();

    ArgumentCaptor<CafeTableGroup> opened = ArgumentCaptor.forClass(CafeTableGroup.class);
    verify(groups).save(opened.capture());
    assertEquals("12", opened.getValue().getTokenNo());
    assertEquals("Token 12", inserted().getTableName());
    assertEquals("12", out.getTokenNo());
  }

  @Test
  void theShopQrNeverClaimsOrRefusesAsTakenEvenWithOneCustomerPerTable() {
    shopQrWithToken("3");
    oneCustomerPerTable(new Session(sessionOf("Someone", "9000000000"), null, List.of()));

    firstOrder();

    verify(claim, never()).tryClaim(any(), anyString(), any());
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    assertFalse(service.menu("tok", "ip").isTableTaken());
    assertTrue(service.menu("tok", "ip").isShopQr());
  }

  @Test
  void theShopQrTakesMoreOpenOrdersThanATable() {
    shopQrWithToken("4");
    pricedAs(null, "Latte", 1, "100");
    when(template.count(any(Query.class), eq(CafeTableOrder.class))).thenReturn(10L);

    firstOrder();

    when(template.count(any(Query.class), eq(CafeTableOrder.class))).thenReturn(50L);
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k2", order("menu:m1", 1), "ip"));
  }

  @Test
  void aTableGuestHasNoToken() {
    pricedAs(null, "Latte", 1, "100");

    CafeQrOrderResponse out = firstOrder();

    assertNull(out.getTokenNo());
    assertEquals("T1", inserted().getTableName());
  }

  @Test
  void theMenuCarriesTheShopLogoUnderTheTablesOwnToken() {
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    assertNull(service.menu("tok", "ip").getLogoUrl());

    String key = com.inventory.product.branding.BrandingAssetKeys.newMenuPhotoKey(SHOP, "image/png");
    settings.setLogoPhotoKey(key);
    assertEquals(
        "/api/public/cafe/t/tok/photos/" + com.inventory.product.branding.BrandingAssetKeys.menuPhotoFile(key),
        service.menu("tok", "ip").getLogoUrl());
  }

  // ---------------------------------------------------------------- any time (PAY_ANY)

  @Test
  void anyTimeOrdersGoStraightToTheCashierWithThePayLastHold() {
    settings.setPaymentTiming(CafePaymentTiming.PAY_ANY);
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    Instant before = Instant.now();

    CafeQrOrderResponse out = service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "ip");

    assertEquals(CafeTableOrderStatus.READY, out.getStatus());
    var at = ArgumentCaptor.forClass(Instant.class);
    verify(holds).claim(eq(SHOP), eq("lotA"), anyString(), eq(1), eq(3), at.capture());
    assertTrue(at.getValue().isAfter(before.plus(CafeHoldPolicy.PAY_LAST_UNTOUCHED).minusSeconds(5)));
  }

  @Test
  void anyTimeLetsTheGuestSayTheyPaidForAnUnsentOrder() {
    settings.setPaymentTiming(CafePaymentTiming.PAY_ANY);
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.READY);
    o.setItems(List.of());
    when(orders.findByIdAndGroupId("o1", "g1")).thenReturn(Optional.of(o));
    CafeTableOrder claimed = new CafeTableOrder();
    claimed.setId("o1");
    claimed.setShopId(SHOP);
    claimed.setGroupId("g1");
    claimed.setStatus(CafeTableOrderStatus.CUSTOMER_SAYS_PAID);
    claimed.setItems(List.of());
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    when(template.findAndModify(query.capture(), any(), any(), eq(CafeTableOrder.class))).thenReturn(claimed);

    assertEquals(CafeTableOrderStatus.CUSTOMER_SAYS_PAID, service.paidClaim("sec", "o1").getStatus());
    assertTrue(query.getValue().getQueryObject().toString().contains("READY"), "READY may be claimed");
  }

  @Test
  void payLastStillRefusesAPaidClaimOnAnUnsentOrder() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.READY);
    when(orders.findByIdAndGroupId("o1", "g1")).thenReturn(Optional.of(o));
    when(orders.findById("o1")).thenReturn(Optional.of(o));
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    when(template.findAndModify(query.capture(), any(), any(), eq(CafeTableOrder.class))).thenReturn(null);

    service.paidClaim("sec", "o1");

    assertFalse(query.getValue().getQueryObject().toString().contains("READY"));
  }
}
