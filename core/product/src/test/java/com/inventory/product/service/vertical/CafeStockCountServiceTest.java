package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.IngredientLotChange;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.SaveCafeStockCountRequest;
import com.inventory.product.rest.dto.response.CafeStockCountResponse;
import com.inventory.product.rest.dto.response.CafeStockSheetResponse;
import com.inventory.user.api.ShopPermissions;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeStockCountServiceTest {

  static final String SHOP = "shop-1";
  static final String OWNER = "owner-1";
  static final String REQ = "count-0000001";

  private MongoTemplate mongo;
  private ShopPermissions permissions;
  private ShopRepository shops;
  private CafeRecipeDeduction deduction;
  private CafeStockCountService service;
  private final List<Inventory> lots = new ArrayList<>();
  private final List<Product> products = new ArrayList<>();
  /** lot id → base units added (negative: taken). */
  private final Map<String, Integer> lotWrites = new HashMap<>();

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    mongo = mock(MongoTemplate.class);
    permissions = mock(ShopPermissions.class);
    when(permissions.hasManagerAccess(SHOP, OWNER)).thenReturn(true);
    MongoTx tx = mock(MongoTx.class);
    when(tx.run(eq(MongoTx.STOCK_COUNT), eq(CafeRecipeDeduction.LOCK_PREFIX + SHOP), ArgumentMatchers.<Supplier<CafeStockCount>>any()))
        .thenAnswer(inv -> ((Supplier<CafeStockCount>) inv.getArgument(2)).get());
    deduction = mock(CafeRecipeDeduction.class);
    shops = mock(ShopRepository.class);
    givenShop("cafe");
    service = new CafeStockCountService(mongo, tx, permissions, deduction, shops);

    product("potato", "Potato");
    when(mongo.find(any(Query.class), eq(Product.class))).thenAnswer(inv -> {
      Document q = ((Query) inv.getArgument(0)).getQueryObject();
      List<?> ids = (List<?>) ((Document) q.get("_id")).get("$in");
      return products.stream().filter(p -> SHOP.equals(q.get("shopId")) && SHOP.equals(p.getShopId())
          && ids.contains(p.getId())).toList();
    });
    when(mongo.find(any(Query.class), eq(Inventory.class))).thenAnswer(inv -> lots);
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Inventory.class))).thenAnswer(inv -> {
      Document q = ((Query) inv.getArgument(0)).getQueryObject();
      Document set = (Document) ((Update) inv.getArgument(1)).getUpdateObject().get("$inc");
      lotWrites.merge((String) q.get("_id"), (Integer) set.get("currentBaseCount"), Integer::sum);
      return UpdateResult.acknowledged(1, 1L, null);
    });
    when(mongo.insert(any(CafeStockCount.class))).thenAnswer(inv -> inv.getArgument(0));
  }

  void givenShop(String verticalId) {
    Shop shop = new Shop();
    shop.setVerticalId(verticalId);
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
  }

  void product(String id, String name) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(name);
    p.setBaseUnit("GMS");
    products.add(p);
  }

  void lot(String id, String productId, int current, String expiry, String received) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setShopId(SHOP);
    lot.setProductId(productId);
    lot.setCurrentBaseCount(current);
    lot.setExpiryDate(expiry == null ? null : Instant.parse(expiry + "T00:00:00Z"));
    lot.setReceivedDate(received == null ? null : Instant.parse(received + "T00:00:00Z"));
    lots.add(lot);
  }

  static SaveCafeStockCountRequest count(Object... productEntryCounted) {
    SaveCafeStockCountRequest r = new SaveCafeStockCountRequest();
    r.setRequestId(REQ);
    List<SaveCafeStockCountRequest.Line> lines = new ArrayList<>();
    for (int i = 0; i < productEntryCounted.length; i += 3) {
      SaveCafeStockCountRequest.Line l = new SaveCafeStockCountRequest.Line();
      l.setProductId((String) productEntryCounted[i]);
      l.setSystemAtEntry(productEntryCounted[i + 1] == null ? null : new BigDecimal(productEntryCounted[i + 1].toString()));
      l.setCounted(productEntryCounted[i + 2] == null ? null : new BigDecimal(productEntryCounted[i + 2].toString()));
      lines.add(l);
    }
    r.setLines(lines);
    return r;
  }

  static CafeStockCount.Line storedLine(String productId, int entry, int counted) {
    CafeStockCount.Line l = new CafeStockCount.Line();
    l.setProductId(productId);
    l.setSystemAtEntry(entry);
    l.setCounted(counted);
    return l;
  }

  CafeStockCount saved() {
    ArgumentCaptor<CafeStockCount> c = ArgumentCaptor.forClass(CafeStockCount.class);
    verify(mongo).insert(c.capture());
    return c.getValue();
  }

  @Test
  void aCashierCannotSeeTheSheetCountOrList() {
    for (Runnable call : List.<Runnable>of(
        () -> service.sheet(SHOP, "cashier"),
        () -> service.save(SHOP, "cashier", count("potato", 1000, 800)),
        () -> service.list(SHOP, "cashier"))) {
      BaseException e = assertThrows(BaseException.class, call::run);
      assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    }
    verifyNoInteractions(mongo, deduction);
  }

  @Test
  void savingACountIsRefusedForAShopThatIsNotACafe() {
    givenShop("medical");
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.save(SHOP, OWNER, count("potato", 1000, 800)));
    assertEquals("This shop's vertical does not support throw away or stock counts", e.getMessage());
    verifyNoInteractions(mongo, deduction);
  }

  @Test
  void theSheetIsRefusedForAShopThatIsNotACafe() {
    givenShop("medical");
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.sheet(SHOP, OWNER));
    assertEquals("This shop's vertical does not support throw away or stock counts", e.getMessage());
    verifyNoInteractions(mongo, deduction);
  }

  @Test
  void theCountListIsRefusedForAShopThatIsNotACafe() {
    givenShop("medical");
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.list(SHOP, OWNER));
    assertEquals("This shop's vertical does not support throw away or stock counts", e.getMessage());
    verifyNoInteractions(mongo, deduction);
  }

  @Test
  void theReportIsRefusedForAShopThatIsNotACafe() {
    givenShop("medical");
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.report(SHOP, OWNER, "c1", "c2"));
    assertEquals("This shop's vertical does not support throw away or stock counts", e.getMessage());
    verifyNoInteractions(mongo, deduction);
  }

  @Test
  void pendingRecipeUseIsFinishedBeforeStockIsReadOrApplied() {
    lot("lot-1", "potato", 900, null, null);
    CafeRecipe r = new CafeRecipe();
    CafeRecipe.Line l = new CafeRecipe.Line();
    l.setProductId("potato");
    r.setLines(List.of(l));
    when(mongo.find(any(Query.class), eq(CafeRecipe.class))).thenReturn(List.of(r));

    service.sheet(SHOP, OWNER);
    InOrder sheet = inOrder(deduction, mongo);
    sheet.verify(deduction).finishPending(SHOP);
    sheet.verify(mongo).find(any(Query.class), eq(Inventory.class));

    service.save(SHOP, OWNER, count("potato", 900, 800));
    InOrder save = inOrder(deduction, mongo);
    save.verify(deduction, times(2)).finishPending(SHOP);
    save.verify(mongo).insert(any(CafeStockCount.class));
  }

  @Test
  void theSameRequestWithADifferentCountIsAConflict() {
    CafeStockCount stored = new CafeStockCount();
    stored.setId(SHOP + "|" + REQ);
    CafeStockCount.Line line = new CafeStockCount.Line();
    line.setProductId("potato");
    line.setSystemAtEntry(1000);
    line.setCounted(800);
    stored.setLines(List.of(line));
    when(mongo.findById(SHOP + "|" + REQ, CafeStockCount.class)).thenReturn(stored);
    lot("lot-1", "potato", 900, null, null);

    BaseException e = assertThrows(BaseException.class,
        () -> service.save(SHOP, OWNER, count("potato", 1000, 700)));
    assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, e.getErrorCode());
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void amountsAboveTheCapAreRefused() {
    lot("lot-1", "potato", 900, null, null);
    assertThrows(ValidationException.class, () -> service.save(SHOP, OWNER, count("potato", 900, 100000001)));
    assertThrows(ValidationException.class, () -> service.save(SHOP, OWNER, count("potato", 100000001, 5)));
    verify(mongo, never()).insert(any(CafeStockCount.class));
  }

  @Test
  void appliesTheDifferenceNotTheCount() {
    // the counter saw 1000 and weighed 800; a sale took 100 before saving, so 900 is left now
    lot("lot-1", "potato", 900, null, null);

    CafeStockCountResponse out = service.save(SHOP, OWNER, count("potato", 1000, 800));

    assertEquals(Map.of("lot-1", -200), lotWrites); // 700 left: the sale is kept, not overwritten to 800
    CafeStockCountResponse.Line line = out.getLines().get(0);
    assertEquals(1000, line.getSystemAtEntry());
    assertEquals(900, line.getSystemAtSave());
    assertEquals(800, line.getCounted());
    assertEquals(200, line.getLoss());
    assertEquals(-200, line.getApplied());
    assertEquals(OWNER, out.getUserId());
  }

  @Test
  void aLossTakesEarliestExpiryFirst() {
    lot("lot-none", "potato", 1000, null, null);
    lot("lot-late", "potato", 1000, "2027-03-01", null);
    lot("lot-early", "potato", 100, "2027-01-01", null);

    service.save(SHOP, OWNER, count("potato", 2100, 1800));

    assertEquals(Map.of("lot-early", -100, "lot-late", -200), lotWrites);
    assertEquals(List.of(new IngredientLotChange("lot-early", -100), new IngredientLotChange("lot-late", -200)),
        saved().getLines().get(0).getLots());
  }

  @Test
  void aLossBeyondStockStopsAtZeroAndSaysSo() {
    lot("lot-1", "potato", 300, null, null);

    CafeStockCountResponse.Line line = service.save(SHOP, OWNER, count("potato", 1000, 0)).getLines().get(0);

    assertEquals(Map.of("lot-1", -300), lotWrites);
    assertEquals(1000, line.getLoss());
    assertEquals(-300, line.getApplied());
  }

  @Test
  void foundExtraIsANegativeLossOnTheLotOnTheShelf() {
    lot("lot-empty-early", "potato", 0, "2026-12-30", null);
    lot("lot-shelf", "potato", 500, "2027-02-01", null);
    lot("lot-later", "potato", 500, "2027-05-01", null);

    CafeStockCountResponse.Line line = service.save(SHOP, OWNER, count("potato", 1000, 1200)).getLines().get(0);

    assertEquals(Map.of("lot-shelf", 200), lotWrites);
    assertEquals(-200, line.getLoss());
    assertEquals(200, line.getApplied());
  }

  @Test
  void foundExtraWithEveryLotEmptyGoesToTheNewestLot() {
    lot("lot-old", "potato", 0, null, "2026-11-01");
    lot("lot-new", "potato", 0, null, "2026-12-20");
    lot("lot-mid", "potato", 0, "2026-12-01", "2026-12-01");

    service.save(SHOP, OWNER, count("potato", 0, 400));

    assertEquals(Map.of("lot-new", 400), lotWrites);
  }

  @Test
  void anIngredientNeverReceivedCannotGainStock() {
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.save(SHOP, OWNER, count("potato", 0, 400)));
    assertTrue(e.getMessage().contains("Potato"), e.getMessage());
    verify(mongo, never()).insert(any(CafeStockCount.class));
  }

  @Test
  void anUnchangedLineWritesNoLot() {
    lot("lot-1", "potato", 500, null, null);
    CafeStockCountResponse.Line line = service.save(SHOP, OWNER, count("potato", 500, 500)).getLines().get(0);
    assertTrue(lotWrites.isEmpty());
    assertEquals(0, line.getLoss());
    assertEquals(0, line.getApplied());
  }

  @Test
  void theSameRequestTwiceAppliesOnce() {
    CafeStockCount stored = new CafeStockCount();
    stored.setId(SHOP + "|" + REQ);
    stored.setUserId(OWNER);
    stored.setLines(List.of(storedLine("potato", 1000, 800)));
    when(mongo.findById(SHOP + "|" + REQ, CafeStockCount.class)).thenReturn(stored);
    lot("lot-1", "potato", 900, null, null);

    CafeStockCountResponse out = service.save(SHOP, OWNER, count("potato", 1000, 800));

    assertEquals(SHOP + "|" + REQ, out.getId());
    assertTrue(lotWrites.isEmpty());
    verify(mongo, never()).insert(any(CafeStockCount.class));
  }

  @Test
  void aRaceOnOneRequestReturnsTheStoredCount() {
    lot("lot-1", "potato", 900, null, null);
    CafeStockCount stored = new CafeStockCount();
    stored.setId(SHOP + "|" + REQ);
    stored.setLines(List.of(storedLine("potato", 1000, 800)));
    when(mongo.insert(any(CafeStockCount.class))).thenThrow(new DuplicateKeyException("dup"));
    when(mongo.findById(SHOP + "|" + REQ, CafeStockCount.class)).thenReturn(null, stored);

    assertEquals(SHOP + "|" + REQ, service.save(SHOP, OWNER, count("potato", 1000, 800)).getId());
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void badLinesAreRefused() {
    lot("lot-1", "potato", 900, null, null);
    product("onion", "Onion");
    products.get(1).setShopId("other-shop");
    List<SaveCafeStockCountRequest> bad = List.of(
        count("potato", 1000, "800.5"),
        count("potato", "-1", 800),
        count("potato", 1000, "-3"),
        count("potato", 1000, null),
        count("potato", 1000, 800, "potato", 1000, 700),
        count(),
        count("onion", 10, 5),
        count("missing", 10, 5));
    for (SaveCafeStockCountRequest r : bad) {
      assertThrows(ValidationException.class, () -> service.save(SHOP, OWNER, r));
    }
    SaveCafeStockCountRequest noId = count("potato", 1000, 800);
    noId.setRequestId(" ");
    assertThrows(ValidationException.class, () -> service.save(SHOP, OWNER, noId));
    verify(mongo, never()).insert(any(CafeStockCount.class));
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void sheetListsRecipeIngredientsWithStock() {
    product("cheese", "Cheese");
    CafeRecipe pizza = new CafeRecipe();
    pizza.setTarget("menu:pizza");
    CafeRecipe.Line l1 = new CafeRecipe.Line();
    l1.setProductId("potato");
    CafeRecipe.Line l2 = new CafeRecipe.Line();
    l2.setProductId("cheese");
    pizza.setLines(List.of(l1, l2));
    when(mongo.find(any(Query.class), eq(CafeRecipe.class))).thenReturn(List.of(pizza));
    lot("lot-1", "potato", 700, null, null);
    lot("lot-2", "potato", 300, null, null);

    CafeStockSheetResponse sheet = service.sheet(SHOP, OWNER);

    assertEquals(2, sheet.getLines().size());
    assertEquals("Cheese", sheet.getLines().get(0).getName());
    assertEquals(0, sheet.getLines().get(0).getSystemStock());
    assertEquals("Potato", sheet.getLines().get(1).getName());
    assertEquals(1000, sheet.getLines().get(1).getSystemStock());
  }
}
