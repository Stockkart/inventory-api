package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipe;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

/**
 * Recipe deduction against a real MongoDB: once per bill, short stock, lot order, the saved cutoff,
 * and (with a replica set) all-or-nothing.
 *
 * <pre>
 *   mvn -pl core/product -am test -Dtest=CafeRecipeDeductionIT -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/sk_recipes_it
 * </pre>
 *
 * Add {@code -Dstockkart.test.mongo.rs.uri=mongodb://127.0.0.1:27019/sk_recipes_it?directConnection=true}
 * (a one-node replica set, see {@code MongoTxIT}) to run it with real transactions.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeRecipeDeductionIT {

  static final String SHOP = "shop-it";

  private static MongoClient client;
  private static MongoTemplate template;
  private static CafeRecipeDeduction deduction;
  private static boolean transactions;

  @BeforeAll
  static void connect() {
    String rs = System.getProperty("stockkart.test.mongo.rs.uri");
    transactions = rs != null && !rs.isBlank();
    String uri = transactions ? rs : System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    SimpleMongoClientDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, db);
    template = new MongoTemplate(factory);
    deduction = new CafeRecipeDeduction(template, new MongoTx(factory, transactions, 5, 3, 15000));
  }

  @AfterAll
  static void tearDown() {
    if (template != null) {
      template.getDb().drop();
    }
    if (client != null) {
      client.close();
    }
  }

  @BeforeEach
  void clean() {
    template.getDb().drop();
    // collections exist before a transaction writes to them, as in the app
    for (String c : List.of("purchases", "inventory", "product", "cafe_recipes", "cafe_recipe_consumptions",
        "cafe_recipe_cutoffs")) {
      template.createCollection(c);
    }
  }

  static void bill(String id, Instant soldAt, Object... refQty) {
    List<Document> items = new ArrayList<>();
    for (int i = 0; i < refQty.length; i += 2) {
      items.add(new Document("sellableRef", refQty[i]).append("sellMode", "menu")
          .append("quantity", new Decimal128(new BigDecimal(refQty[i + 1].toString()))));
    }
    template.getCollection("purchases").insertOne(new Document("_id", id).append("shopId", SHOP)
        .append("status", "COMPLETED").append("soldAt", Date.from(soldAt)).append("items", items));
  }

  static void recipe(String target, String productId, int quantity) {
    CafeRecipe r = new CafeRecipe();
    r.setId(CafeRecipe.idOf(SHOP, target));
    r.setShopId(SHOP);
    r.setTarget(target);
    CafeRecipe.Line l = new CafeRecipe.Line();
    l.setProductId(productId);
    l.setQuantity(quantity);
    r.setLines(List.of(l));
    template.save(r);
  }

  static void lot(String id, String productId, int current, String expiry) {
    Document lot = new Document("_id", id).append("shopId", SHOP).append("productId", productId)
        .append("currentBaseCount", current).append("soldBaseCount", 0)
        .append("currentCount", new Decimal128(new BigDecimal(current)));
    if (expiry != null) {
      lot.append("expiryDate", Date.from(Instant.parse(expiry + "T00:00:00Z")));
    }
    template.getCollection("inventory").insertOne(lot);
  }

  static int stock(String lotId) {
    return template.getCollection("inventory").find(new Document("_id", lotId)).first().getInteger("currentBaseCount");
  }

  static Document record(String billId) {
    return template.getCollection("cafe_recipe_consumptions").find(new Document("_id", billId)).first();
  }

  static boolean marked(String billId) {
    return Boolean.TRUE.equals(template.getCollection("purchases").find(new Document("_id", billId)).first()
        .getBoolean("stockDeducted"));
  }

  @Test
  void deductsOnceAcrossRetries() {
    bill("b1", Instant.now(), "menu:chai", 2);
    recipe("menu:chai", "milk", 150);
    lot("lot-milk", "milk", 1000, null);

    assertTrue(deduction.deductBill(SHOP, "b1"));
    assertFalse(deduction.deductBill(SHOP, "b1"));
    template.getCollection("purchases").updateOne(new Document("_id", "b1"),
        new Document("$unset", new Document("stockDeducted", ""))); // a whole-bill save lost the mark
    assertFalse(deduction.deductBill(SHOP, "b1"));

    assertEquals(700, stock("lot-milk"));
    assertTrue(marked("b1"));
    assertEquals(1, template.getCollection("cafe_recipe_consumptions").countDocuments());
    Document soldBase = template.getCollection("inventory").find(new Document("_id", "lot-milk")).first();
    assertEquals(0, soldBase.getInteger("soldBaseCount"));
    assertEquals(new Decimal128(new BigDecimal("700.0000")), soldBase.get("currentCount"));
  }

  @Test
  void shortStockEndsAtZeroWithShortfall() {
    bill("b1", Instant.now(), "menu:chips", 1);
    recipe("menu:chips", "potato", 1300);
    lot("lot-potato", "potato", 1000, null);

    deduction.deductBill(SHOP, "b1");

    assertEquals(0, stock("lot-potato"));
    Document line = record("b1").getList("lines", Document.class).get(0);
    assertEquals(1300, line.getInteger("expected"));
    assertEquals(1000, line.getInteger("deducted"));
    assertEquals(300, line.getInteger("shortfall"));
  }

  @Test
  void earliestExpiryLotGoesFirst() {
    bill("b1", Instant.now(), "menu:chai", 1);
    recipe("menu:chai", "milk", 300);
    lot("lot-none", "milk", 1000, null);
    lot("lot-late", "milk", 1000, "2027-03-01");
    lot("lot-early", "milk", 200, "2027-01-01");

    deduction.deductBill(SHOP, "b1");

    assertEquals(0, stock("lot-early"));
    assertEquals(900, stock("lot-late"));
    assertEquals(1000, stock("lot-none"));
  }

  @Test
  void catchUpSkipsBillsBeforeTheCutoff() {
    Instant firstRecipe = Instant.now().minus(Duration.ofHours(1));
    template.getCollection("cafe_recipe_cutoffs").insertOne(
        new Document("_id", SHOP).append("shopId", SHOP).append("firstRecipeAt", Date.from(firstRecipe)));
    recipe("menu:chai", "milk", 100);
    lot("lot-milk", "milk", 1000, null);
    bill("before", firstRecipe.minus(Duration.ofMinutes(5)), "menu:chai", 1);
    bill("missed", firstRecipe.plus(Duration.ofMinutes(5)), "menu:chai", 1);
    bill("this", Instant.now(), "menu:chai", 1);

    deduction.catchUp(SHOP);

    assertFalse(marked("before"));
    assertNull(record("before"));
    assertTrue(marked("missed"));
    assertTrue(marked("this"));
    assertEquals(800, stock("lot-milk"));
  }

  @Test
  void aFailureMidwayNeverDeductsTwice() {
    bill("b1", Instant.now(), "menu:chai", 1);
    CafeRecipe r = new CafeRecipe();
    r.setId(CafeRecipe.idOf(SHOP, "menu:chai"));
    r.setShopId(SHOP);
    r.setTarget("menu:chai");
    CafeRecipe.Line milk = new CafeRecipe.Line();
    milk.setProductId("milk");
    milk.setQuantity(100);
    CafeRecipe.Line sugar = new CafeRecipe.Line();
    sugar.setProductId("sugar");
    sugar.setQuantity(10);
    r.setLines(List.of(milk, sugar));
    template.save(r);
    lot("lot-milk", "milk", 1000, null);
    // a display count stored as text: its $inc fails after the milk lot was already written
    template.getCollection("inventory").insertOne(new Document("_id", "lot-sugar").append("shopId", SHOP)
        .append("productId", "sugar").append("currentBaseCount", 500).append("currentCount", "500"));

    assertThrows(RuntimeException.class, () -> deduction.deductBill(SHOP, "b1"));

    if (transactions) {
      assertEquals(1000, stock("lot-milk"), "rolled back");
      assertNull(record("b1"));
      assertFalse(marked("b1"));
    } else {
      // no transaction: the record went first, so a retry only marks the bill
      assertEquals(900, stock("lot-milk"));
      assertNotNull(record("b1"));
      assertFalse(deduction.deductBill(SHOP, "b1"));
      assertEquals(900, stock("lot-milk"));
      assertTrue(marked("b1"));
    }
  }
}
