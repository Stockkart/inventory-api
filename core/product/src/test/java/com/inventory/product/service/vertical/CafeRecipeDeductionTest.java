package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeConsumption;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.UnitConversion;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeRecipeDeductionTest {

  static final String SHOP = "shop-1";
  static final String BILL = "bill-1";

  private MongoTemplate mongo;
  private MongoTx tx;
  private CafeRecipeDeduction deduction;
  private Purchase bill;
  private final List<CafeRecipe> recipes = new ArrayList<>();
  private final List<Inventory> lots = new ArrayList<>();
  private final List<Product> products = new ArrayList<>();
  /** lot id → {@code $inc} document written for it. */
  private final Map<String, Document> lotWrites = new HashMap<>();

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    mongo = mock(MongoTemplate.class);
    tx = mock(MongoTx.class);
    when(tx.run(eq(MongoTx.RECIPE_DEDUCTION), anyString(), ArgumentMatchers.<Supplier<Boolean>>any()))
        .thenAnswer(inv -> ((Supplier<Boolean>) inv.getArgument(2)).get());
    deduction = new CafeRecipeDeduction(mongo, tx);

    bill = new Purchase();
    bill.setId(BILL);
    bill.setShopId(SHOP);
    bill.setStatus(PurchaseStatus.COMPLETED);
    bill.setSoldAt(Instant.parse("2026-12-24T10:00:00Z"));
    bill.setItems(new ArrayList<>());
    when(mongo.findOne(any(Query.class), eq(Purchase.class))).thenAnswer(inv -> bill);
    when(mongo.exists(any(Query.class), eq(CafeRecipeConsumption.class))).thenReturn(false);
    when(mongo.find(any(Query.class), eq(CafeRecipe.class))).thenAnswer(inv -> {
      Query q = inv.getArgument(0);
      List<?> wanted = (List<?>) ((Document) q.getQueryObject().get("target")).get("$in");
      return recipes.stream().filter(r -> wanted.contains(r.getTarget())).toList();
    });
    when(mongo.find(any(Query.class), eq(Inventory.class))).thenAnswer(inv -> lots);
    when(mongo.find(any(Query.class), eq(Product.class))).thenAnswer(inv -> products);
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Inventory.class))).thenAnswer(inv -> {
      Query q = inv.getArgument(0);
      Update u = inv.getArgument(1);
      lotWrites.put((String) q.getQueryObject().get("_id"), (Document) u.getUpdateObject().get("$inc"));
      return UpdateResult.acknowledged(1, 1L, null);
    });
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
  }

  void sold(String ref, String quantity) {
    PurchaseItem item = new PurchaseItem();
    item.setSellableRef(ref);
    item.setSellMode("menu");
    item.setQuantity(new BigDecimal(quantity));
    bill.getItems().add(item);
  }

  void recipe(String target, Object... productQty) {
    CafeRecipe r = new CafeRecipe();
    r.setShopId(SHOP);
    r.setTarget(target);
    List<CafeRecipe.Line> lines = new ArrayList<>();
    for (int i = 0; i < productQty.length; i += 2) {
      CafeRecipe.Line l = new CafeRecipe.Line();
      l.setProductId((String) productQty[i]);
      l.setQuantity((Integer) productQty[i + 1]);
      lines.add(l);
    }
    r.setLines(lines);
    r.setNoIngredients(lines.isEmpty());
    recipes.add(r);
  }

  void lot(String id, String productId, int current, String expiry) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setShopId(SHOP);
    lot.setProductId(productId);
    lot.setCurrentBaseCount(current);
    lot.setCurrentCount(new BigDecimal(current));
    lot.setExpiryDate(expiry == null ? null : Instant.parse(expiry + "T00:00:00Z"));
    lots.add(lot);
  }

  int taken(String lotId) {
    Document inc = lotWrites.get(lotId);
    return inc == null ? 0 : -((Number) inc.get("currentBaseCount")).intValue();
  }

  CafeRecipeConsumption record() {
    ArgumentCaptor<CafeRecipeConsumption> c = ArgumentCaptor.forClass(CafeRecipeConsumption.class);
    verify(mongo).insert(c.capture());
    return c.getValue();
  }

  CafeRecipeConsumption.Line line(CafeRecipeConsumption record, String productId) {
    return record.getLines().stream().filter(l -> l.getProductId().equals(productId)).findFirst().orElseThrow();
  }

  @Test
  void deductsPortionAndExtrasTimesQuantity() {
    sold("menu:pizza@half~crust=thin~top=paneer", "2");
    recipe("menu:pizza@half", "cheese", 100, "atta", 150);
    recipe("extra:top=paneer", "paneer", 40);
    recipe("extra:crust=thin", "atta", 20);
    lot("lot-cheese", "cheese", 1000, null);
    lot("lot-atta", "atta", 5000, null);
    lot("lot-paneer", "paneer", 500, null);

    assertTrue(deduction.deductBill(SHOP, BILL));

    assertEquals(200, taken("lot-cheese"));
    assertEquals(340, taken("lot-atta"));
    assertEquals(80, taken("lot-paneer"));
    CafeRecipeConsumption record = record();
    assertEquals(BILL, record.getId());
    assertEquals(SHOP, record.getShopId());
    assertEquals(bill.getSoldAt(), record.getSoldAt());
    assertEquals(340, line(record, "atta").getDeducted());
    // the bill is marked last, with a targeted update of that one field
    ArgumentCaptor<Update> mark = ArgumentCaptor.forClass(Update.class);
    verify(mongo).updateFirst(any(Query.class), mark.capture(), eq(Purchase.class));
    assertEquals(new Document("stockDeducted", true), mark.getValue().getUpdateObject().get("$set"));
  }

  @Test
  void sumsOneIngredientAcrossLinesIntoOneWritePerLot() {
    sold("menu:chai", "1");
    sold("menu:coffee", "3");
    recipe("menu:chai", "milk", 100);
    recipe("menu:coffee", "milk", 150);
    lot("lot-milk", "milk", 2000, null);

    deduction.deductBill(SHOP, BILL);

    assertEquals(550, taken("lot-milk"));
    verify(mongo).updateFirst(any(Query.class), any(Update.class), eq(Inventory.class));
  }

  @Test
  void earliestExpiryLotGoesFirstAndDisplayCountsFollowThePack() {
    sold("menu:chai", "1");
    recipe("menu:chai", "milk", 300);
    lot("lot-late", "milk", 1000, "2027-02-01");
    lot("lot-early", "milk", 200, "2027-01-01");
    Product milk = new Product();
    milk.setId("milk");
    milk.setShopId(SHOP);
    milk.setUnitConversions(new UnitConversion("BTL", 1000));
    products.add(milk);

    deduction.deductBill(SHOP, BILL);

    assertEquals(200, taken("lot-early"));
    assertEquals(100, taken("lot-late"));
    assertEquals(new Decimal128(new BigDecimal("-0.1000")), lotWrites.get("lot-late").get("currentCount"));
    assertFalse(lotWrites.get("lot-late").containsKey("soldBaseCount"), "ingredients are used, not sold");
  }

  @Test
  void shortStockRecordsDeductedAndShortfall() {
    sold("menu:chips", "1");
    recipe("menu:chips", "potato", 1300);
    lot("lot-potato", "potato", 1000, null);

    deduction.deductBill(SHOP, BILL);

    assertEquals(1000, taken("lot-potato"));
    CafeRecipeConsumption.Line potato = line(record(), "potato");
    assertEquals(1300, potato.getExpected());
    assertEquals(1000, potato.getDeducted());
    assertEquals(300, potato.getShortfall());
  }

  @Test
  void missingRecipeDeductsNothingAndIsRecorded() {
    sold("menu:pizza@full~crust=thin", "1");
    recipe("extra:crust=thin", "atta", 20);
    lot("lot-atta", "atta", 1000, null);

    deduction.deductBill(SHOP, BILL);

    assertEquals(20, taken("lot-atta"));
    assertEquals(List.of("menu:pizza@full"), record().getMissingTargets());
  }

  @Test
  void noIngredientsIsNotMissing() {
    sold("menu:water", "2");
    recipe("menu:water");

    assertTrue(deduction.deductBill(SHOP, BILL));

    CafeRecipeConsumption record = record();
    assertEquals(List.of(), record.getMissingTargets());
    assertEquals(List.of(), record.getLines());
    verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Inventory.class));
  }

  @Test
  void stockLinesAndTakebacksAreLeftAlone() {
    PurchaseItem stock = new PurchaseItem();
    stock.setSellableRef("inventory:lot-cola");
    stock.setSellMode("direct");
    stock.setQuantity(BigDecimal.ONE);
    bill.getItems().add(stock);
    sold("menu:chai", "0");
    recipe("menu:chai", "milk", 100);
    lot("lot-milk", "milk", 1000, null);

    deduction.deductBill(SHOP, BILL);

    assertTrue(lotWrites.isEmpty());
    assertEquals(List.of(), record().getMissingTargets());
  }

  @Test
  void anExistingRecordOnlyMarksTheBill() {
    when(mongo.exists(any(Query.class), eq(CafeRecipeConsumption.class))).thenReturn(true);
    sold("menu:chai", "1");
    recipe("menu:chai", "milk", 100);
    lot("lot-milk", "milk", 1000, null);

    assertFalse(deduction.deductBill(SHOP, BILL));

    verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Inventory.class));
    verify(mongo, never()).insert(any(CafeRecipeConsumption.class));
    verify(mongo).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void theBillIsReadWithinTheShopOnly() {
    deduction.deductBill(SHOP, BILL);

    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    verify(mongo).findOne(q.capture(), eq(Purchase.class));
    assertEquals(SHOP, q.getValue().getQueryObject().get("shopId"));
    assertEquals(BILL, q.getValue().getQueryObject().get("_id"));
  }

  @Test
  void anotherShopsOrMissingBillIsIgnored() {
    bill = null;

    assertFalse(deduction.deductBill(SHOP, BILL));

    verify(mongo, never()).insert(any(CafeRecipeConsumption.class));
    verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void aBillNotCompletedIsIgnored() {
    bill.setStatus(PurchaseStatus.CREATED);
    sold("menu:chai", "1");

    assertFalse(deduction.deductBill(SHOP, BILL));

    verify(mongo, never()).insert(any(CafeRecipeConsumption.class));
  }

  @Test
  void aLotThatChangedUnderneathFailsTheWholeDeduction() {
    sold("menu:chai", "1");
    recipe("menu:chai", "milk", 100);
    lot("lot-milk", "milk", 1000, null);
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Inventory.class)))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));

    try {
      deduction.deductBill(SHOP, BILL);
    } catch (IllegalStateException expected) {
      verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
      return;
    }
    throw new AssertionError("expected the deduction to fail so its transaction is rolled back");
  }

  @Test
  void lotsAreQueriedForTheShopOnly() {
    sold("menu:chai", "1");
    recipe("menu:chai", "milk", 100);

    deduction.deductBill(SHOP, BILL);

    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(q.capture(), eq(Inventory.class));
    assertEquals(SHOP, q.getValue().getQueryObject().get("shopId"));
    verify(mongo).find(any(Query.class), eq(CafeRecipe.class));
    verify(tx).run(eq(MongoTx.RECIPE_DEDUCTION), anyString(), ArgumentMatchers.<Supplier<Boolean>>any());
  }

  @Test
  void theDeductionNeverQueuesBehindOrAheadOfTheShopsSales() {
    deduction.deductBill(SHOP, BILL);

    // its own turn key: MongoTx serialises a key's flows, and bill completion uses the bare shop id
    verify(tx).run(eq(MongoTx.RECIPE_DEDUCTION), eq("recipe:" + SHOP), ArgumentMatchers.<Supplier<Boolean>>any());
    verify(tx, never()).run(anyString(), eq(SHOP), ArgumentMatchers.<Supplier<Boolean>>any());
  }

  @Test
  void aHugeAmountIsClampedNotAnOverflow() {
    sold("menu:feast", "1000");
    recipe("menu:feast", "rice", Integer.MAX_VALUE);
    lot("lot-rice", "rice", 5000, null);

    assertTrue(deduction.deductBill(SHOP, BILL));

    assertEquals(5000, taken("lot-rice"));
    CafeRecipeConsumption.Line rice = line(record(), "rice");
    assertEquals(Integer.MAX_VALUE, rice.getExpected());
    assertEquals(Integer.MAX_VALUE - 5000, rice.getShortfall());
  }
}
