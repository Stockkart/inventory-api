package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Entitlements;
import com.inventory.pluginengine.cart.CartLineContributor;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.cart.CartSellMode;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.response.CafeQrMenuResponse;
import com.inventory.product.rest.dto.response.CafeQrOrderResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.QuotationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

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
  private CafeQrOrderService service;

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
    service =
        new CafeQrOrderService(
            tables, groups, orders, settingsRepo, shops, menus, inventory, quotations, holds,
            contributors, mapper, checkout, entitlements, limiter, template);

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
    when(quotations.sellReservedBaseQuantitiesForLots(anyString(), any(), any())).thenReturn(Map.of());
    when(contributors.resolveContributor(SHOP)).thenReturn(Optional.of(contributor));
    doAnswer(i -> {
      var cart = i.getArgument(0, com.inventory.product.domain.model.Purchase.class);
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

  // ---- menu / availability

  @Test
  void anUnknownDisabledOrSwitchedOffTableAnswersTheSameNotFound() {
    when(tables.findByQrToken("nope")).thenReturn(Optional.empty());
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("nope")));
    table.setActive(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok")));
    table.setActive(true);
    settings.setEnabled(false);
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok")));
    settings.setEnabled(true);
    org.mockito.Mockito.doThrow(new RuntimeException("plan")).when(entitlements).requireFeature(any(), any());
    assertEquals(ErrorCode.CAFE_ORDERING_UNAVAILABLE, code(() -> service.menu("tok")));
  }

  @Test
  void menuShowsUpiOnlyWhenTheShopChoseTo() {
    Shop shop = new Shop();
    shop.setName("Cafe X");
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
    settings.setUpiId("shop@okaxis");
    settings.setShowUpi(false);
    CafeQrMenuResponse hidden = service.menu("tok");
    assertEquals("Cafe X", hidden.getShopName());
    assertEquals("T1", hidden.getTableName());
    assertTrue(hidden.getUpiId() == null);
    settings.setShowUpi(true);
    assertEquals("shop@okaxis", service.menu("tok").getUpiId());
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
    verify(holds, never()).extend(anyString(), anyString(), anyString(), any());
  }

  @Test
  void payLastExtendsTheHoldToThirtyMinutes() {
    pricedAs("inventory:lotA", "Cake", 1, "120");
    lot("lotA", 3);
    service.placeFirstOrder("tok", "key-1", order("inventory:lotA", 1), "1.1.1.1");
    verify(holds).extend(eq(SHOP), eq("lotA"), anyString(), any(Instant.class));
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
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "key-1")).thenReturn(Optional.of(existing));
    when(groups.findById("g1")).thenReturn(Optional.of(openGroup()));
    CafeQrOrderResponse out = service.placeFirstOrder("tok", "key-1", order("menu:m1", 1), "1.1.1.1");
    assertEquals("o1", out.getId());
    assertEquals("sec", out.getGroupSecret());
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
    verify(limiter, never()).check(anyString(), anyString());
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
    when(orders.countByTableIdAndStatusIn(eq("t1"), any())).thenReturn(10L);
    assertThrows(ValidationException.class, () -> service.placeFirstOrder("tok", "k", order("menu:m1", 1), "ip"));
    verify(holds, never()).claim(anyString(), anyString(), anyString(), anyInt(), anyInt(), any());
  }

  @Test
  void aSessionWithThreeOpenOrdersCannotAddAFourth() {
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    when(orders.countByGroupIdAndStatusIn(eq("g1"), any())).thenReturn(3L);
    assertThrows(ValidationException.class, () -> service.placeOrder("sec", "k", order("menu:m1", 1), "ip"));
  }

  @Test
  void aLaterOrderUsesTheSessionsNameAndPhoneAndWorksWhileTheTableIsDisabled() {
    table.setActive(false);
    when(groups.findByGroupSecret("sec")).thenReturn(Optional.of(openGroup()));
    pricedAs(null, "Latte", 1, "100");
    CafeQrPlaceOrderRequest req = order("menu:m1", 1);
    req.setName(null);
    req.setPhone(null);
    CafeQrOrderResponse out = service.placeOrder("sec", "k2", req, "ip");
    assertEquals(CafeTableOrderStatus.READY, out.getStatus());
    assertEquals(null, out.getGroupSecret());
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
  void paidClaimMovesAwaitingPaymentToCustomerSaysPaidAndLengthensTheHold() {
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
    assertEquals(CafeTableOrderStatus.CUSTOMER_SAYS_PAID, service.paidClaim("sec", "o1").getStatus());
    verify(holds).extend(eq(SHOP), eq("lotA"), eq("o1"), any(Instant.class));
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
    verify(holds, never()).extend(anyString(), anyString(), anyString(), any());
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
}
