package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeWaste;
import com.inventory.product.domain.model.IngredientLotChange;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.RecordCafeWasteRequest;
import com.inventory.product.rest.dto.response.CafeWasteResponse;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeWasteServiceTest {

  static final String SHOP = "shop-1";
  static final String REQ = "req-00000001";

  private MongoTemplate mongo;
  private ShopRepository shops;
  private CafeWasteService service;
  private final List<Inventory> lots = new ArrayList<>();
  /** lot id → base units added (negative: taken). */
  private final Map<String, Integer> lotWrites = new HashMap<>();
  private Product potato;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    mongo = mock(MongoTemplate.class);
    MongoTx tx = mock(MongoTx.class);
    when(tx.run(eq(MongoTx.CAFE_WASTE), eq(CafeRecipeDeduction.LOCK_PREFIX + SHOP), ArgumentMatchers.<Supplier<CafeWaste>>any()))
        .thenAnswer(inv -> ((Supplier<CafeWaste>) inv.getArgument(2)).get());
    shops = mock(ShopRepository.class);
    givenShop("cafe");
    service = new CafeWasteService(mongo, tx, shops);

    potato = new Product();
    potato.setId("potato");
    potato.setShopId(SHOP);
    potato.setName("Potato");
    potato.setBaseUnit("GMS");
    when(mongo.findOne(any(Query.class), eq(Product.class))).thenAnswer(inv -> {
      Document q = ((Query) inv.getArgument(0)).getQueryObject();
      return SHOP.equals(q.get("shopId")) && potato.getId().equals(q.get("_id")) ? potato : null;
    });
    when(mongo.find(any(Query.class), eq(Inventory.class))).thenAnswer(inv -> lots);
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Inventory.class))).thenAnswer(inv -> {
      Document q = ((Query) inv.getArgument(0)).getQueryObject();
      Document set = (Document) ((Update) inv.getArgument(1)).getUpdateObject().get("$inc");
      lotWrites.merge((String) q.get("_id"), (Integer) set.get("currentBaseCount"), Integer::sum);
      return UpdateResult.acknowledged(1, 1L, null);
    });
    when(mongo.insert(any(CafeWaste.class))).thenAnswer(inv -> inv.getArgument(0));
  }

  void givenShop(String verticalId) {
    Shop shop = new Shop();
    shop.setVerticalId(verticalId);
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
  }

  void lot(String id, int current, String expiry) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setShopId(SHOP);
    lot.setProductId("potato");
    lot.setCurrentBaseCount(current);
    lot.setExpiryDate(expiry == null ? null : Instant.parse(expiry + "T00:00:00Z"));
    lots.add(lot);
  }

  static RecordCafeWasteRequest request(String quantity, String reason) {
    RecordCafeWasteRequest r = new RecordCafeWasteRequest();
    r.setRequestId(REQ);
    r.setProductId("potato");
    r.setQuantity(quantity == null ? null : new BigDecimal(quantity));
    r.setReason(reason);
    return r;
  }

  @Test
  void anyMemberCanThrowAway() {
    lot("lot-1", 5000, null);
    CafeWasteResponse out = service.record(SHOP, "cashier-1", request("1000", "Rotten"));
    assertEquals(1000, out.getQuantity());
    assertEquals(1000, out.getDeducted());
    assertEquals("ROTTEN", out.getReason());
    assertEquals("cashier-1", out.getUserId());
    assertEquals(Map.of("lot-1", -1000), lotWrites);
  }

  @Test
  void throwAwayIsRefusedForAShopThatIsNotACafe() {
    givenShop("medical");
    lot("lot-1", 5000, null);
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.record(SHOP, "cashier-1", request("1000", "ROTTEN")));
    assertEquals("This shop's vertical does not support throw away or stock counts", e.getMessage());
    verify(mongo, never()).insert(any(CafeWaste.class));
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void takesEarliestExpiryFirst() {
    lot("lot-none", 5000, null);
    lot("lot-late", 5000, "2027-03-01");
    lot("lot-early", 300, "2027-01-01");
    service.record(SHOP, "u", request("1000", "EXPIRED"));
    assertEquals(Map.of("lot-early", -300, "lot-late", -700), lotWrites);
  }

  @Test
  void moreThanInStockEmptiesTheLotsAndRecordsTheShortfall() {
    lot("lot-1", 600, null);
    ArgumentCaptor<CafeWaste> saved = ArgumentCaptor.forClass(CafeWaste.class);
    CafeWasteResponse out = service.record(SHOP, "u", request("1000", "SPILLED"));
    verify(mongo).insert(saved.capture());
    assertEquals(1000, out.getQuantity());
    assertEquals(600, out.getDeducted());
    assertEquals(400, out.getShortfall());
    assertEquals(List.of(new IngredientLotChange("lot-1", -600)), saved.getValue().getLots());
    assertEquals(Map.of("lot-1", -600), lotWrites);
  }

  @Test
  void theSameRequestTwiceTakesStockOnce() {
    CafeWaste stored = new CafeWaste();
    stored.setId(SHOP + "|" + REQ);
    stored.setProductId("potato");
    stored.setQuantity(1000);
    stored.setReason(CafeWaste.Reason.ROTTEN);
    when(mongo.findById(SHOP + "|" + REQ, CafeWaste.class)).thenReturn(stored);
    lot("lot-1", 5000, null);

    CafeWasteResponse out = service.record(SHOP, "u", request("1000", "ROTTEN"));

    assertEquals(1000, out.getQuantity());
    verify(mongo, never()).insert(any(CafeWaste.class));
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void theSameRequestWithADifferentEntryIsAConflict() {
    CafeWaste stored = new CafeWaste();
    stored.setId(SHOP + "|" + REQ);
    stored.setProductId("potato");
    stored.setQuantity(1000);
    stored.setReason(CafeWaste.Reason.ROTTEN);
    when(mongo.findById(SHOP + "|" + REQ, CafeWaste.class)).thenReturn(stored);
    lot("lot-1", 5000, null);

    for (RecordCafeWasteRequest other : List.of(request("999", "ROTTEN"), request("1000", "SPILLED"))) {
      BaseException e = assertThrows(BaseException.class, () -> service.record(SHOP, "u", other));
      assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, e.getErrorCode());
    }
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void moreThanTheCapIsRefused() {
    assertThrows(ValidationException.class, () -> service.record(SHOP, "u", request("100000001", "ROTTEN")));
  }

  @Test
  void aRaceOnOneRequestReturnsTheStoredEntry() {
    lot("lot-1", 5000, null);
    CafeWaste stored = new CafeWaste();
    stored.setId(SHOP + "|" + REQ);
    stored.setProductId("potato");
    stored.setQuantity(1000);
    stored.setReason(CafeWaste.Reason.ROTTEN);
    stored.setUserId("first-tap");
    when(mongo.insert(any(CafeWaste.class))).thenThrow(new DuplicateKeyException("dup"));
    when(mongo.findById(SHOP + "|" + REQ, CafeWaste.class)).thenReturn(null, stored);

    CafeWasteResponse out = service.record(SHOP, "u", request("1000", "ROTTEN"));

    assertEquals("first-tap", out.getUserId());
    assertTrue(lotWrites.isEmpty());
  }

  @Test
  void anotherShopsProductIsRefused() {
    potato.setShopId("other");
    RecordCafeWasteRequest r = request("1000", "ROTTEN");
    r.setProductId("not-here");
    assertThrows(ValidationException.class, () -> service.record(SHOP, "u", r));
    verify(mongo, never()).insert(any(CafeWaste.class));
  }

  @Test
  void quantityMustBeAWholeNumberAboveZero() {
    for (String bad : new String[] {"0", "-5", "1.5", null}) {
      assertThrows(ValidationException.class, () -> service.record(SHOP, "u", request(bad, "ROTTEN")), bad);
    }
    verify(mongo, never()).insert(any(CafeWaste.class));
  }

  @Test
  void aReasonIsRequired() {
    assertThrows(ValidationException.class, () -> service.record(SHOP, "u", request("10", null)));
    assertThrows(ValidationException.class, () -> service.record(SHOP, "u", request("10", "STOLEN")));
  }

  @Test
  void aRequestIdIsRequired() {
    RecordCafeWasteRequest r = request("10", "ROTTEN");
    r.setRequestId(null);
    assertThrows(ValidationException.class, () -> service.record(SHOP, "u", r));
    verify(mongo, never()).findById(anyString(), eq(CafeWaste.class));
  }

  @Test
  void theEntryIsKeyedByShopAndRequest() {
    lot("lot-1", 5000, null);
    ArgumentCaptor<CafeWaste> saved = ArgumentCaptor.forClass(CafeWaste.class);
    service.record(SHOP, "u", request("10", "OTHER"));
    verify(mongo).insert(saved.capture());
    assertEquals(SHOP + "|" + REQ, saved.getValue().getId());
    assertEquals(SHOP, saved.getValue().getShopId());
    assertSame(CafeWaste.Reason.OTHER, saved.getValue().getReason());
  }
}
