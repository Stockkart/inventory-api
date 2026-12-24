package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.RecordCafeWasteRequest;
import com.inventory.product.rest.dto.request.SaveCafeStockCountRequest;
import com.inventory.product.rest.dto.response.CafeStockCountResponse;
import com.inventory.product.rest.dto.response.CafeStockReportResponse;
import com.inventory.user.api.ShopPermissions;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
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
 * Throw away and stock counts against a real MongoDB: once per request, sales between entry and
 * save kept, found stock, the report, and (with a replica set) all-or-nothing.
 *
 * <pre>
 *   mvn -pl core/product -am test -Dtest=CafeWasteCountIT -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/sk_waste_count_it
 * </pre>
 *
 * Add {@code -Dstockkart.test.mongo.rs.uri=mongodb://127.0.0.1:27020/sk_waste_count_it?directConnection=true}
 * (a one-node replica set) to run it with real transactions.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeWasteCountIT {

  static final String SHOP = "shop-it";
  static final String OWNER = "owner-it";

  private static MongoClient client;
  private static MongoTemplate template;
  private static CafeWasteService waste;
  private static CafeStockCountService counts;
  private static CafeRecipeDeduction deduction;
  private static boolean transactions;
  private static int requests;

  @BeforeAll
  static void connect() {
    String rs = System.getProperty("stockkart.test.mongo.rs.uri");
    transactions = rs != null && !rs.isBlank();
    String uri = transactions ? rs : System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    SimpleMongoClientDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, db);
    template = new MongoTemplate(factory);
    MongoTx tx = new MongoTx(factory, transactions, 5, 3, 15000);
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasManagerAccess(anyString(), anyString())).thenReturn(true);
    ShopRepository shops = mock(ShopRepository.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
    waste = new CafeWasteService(template, tx, shops);
    deduction = new CafeRecipeDeduction(template, tx);
    counts = new CafeStockCountService(template, tx, permissions, deduction, shops);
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
    for (String c : List.of("inventory", "product", "purchases", "cafe_recipes", "cafe_recipe_consumptions",
        "cafe_recipe_cutoffs", "cafe_waste", "cafe_stock_counts")) {
      template.createCollection(c);
    }
    product("potato", "Potato");
    product("milk", "Milk");
  }

  static void product(String id, String name) {
    template.getCollection("product").insertOne(new Document("_id", id).append("shopId", SHOP)
        .append("name", name).append("baseUnit", "GMS"));
  }

  static void lot(String id, String productId, int current, String expiry, Instant received) {
    Document lot = new Document("_id", id).append("shopId", SHOP).append("productId", productId)
        .append("currentBaseCount", current).append("receivedBaseCount", current).append("soldBaseCount", 0)
        .append("currentCount", new Decimal128(new BigDecimal(current)));
    if (expiry != null) {
      lot.append("expiryDate", Date.from(Instant.parse(expiry + "T00:00:00Z")));
    }
    if (received != null) {
      lot.append("receivedDate", Date.from(received));
    }
    template.getCollection("inventory").insertOne(lot);
  }

  static int stock(String lotId) {
    return template.getCollection("inventory").find(new Document("_id", lotId)).first().getInteger("currentBaseCount");
  }

  static RecordCafeWasteRequest thrown(String requestId, String productId, int quantity) {
    RecordCafeWasteRequest r = new RecordCafeWasteRequest();
    r.setRequestId(requestId);
    r.setProductId(productId);
    r.setQuantity(BigDecimal.valueOf(quantity));
    r.setReason("Rotten");
    return r;
  }

  static SaveCafeStockCountRequest count(Object... productEntryCounted) {
    SaveCafeStockCountRequest r = new SaveCafeStockCountRequest();
    r.setRequestId("count-it-" + (++requests));
    List<SaveCafeStockCountRequest.Line> lines = new ArrayList<>();
    for (int i = 0; i < productEntryCounted.length; i += 3) {
      SaveCafeStockCountRequest.Line l = new SaveCafeStockCountRequest.Line();
      l.setProductId((String) productEntryCounted[i]);
      l.setSystemAtEntry(BigDecimal.valueOf((Integer) productEntryCounted[i + 1]));
      l.setCounted(BigDecimal.valueOf((Integer) productEntryCounted[i + 2]));
      lines.add(l);
    }
    r.setLines(lines);
    return r;
  }

  static void tick() throws InterruptedException {
    Thread.sleep(15); // Mongo dates are millisecond precision: keep events in order
  }

  @Test
  void wasteTwiceWithOneRequestTakesOnce() {
    lot("lot-early", "potato", 300, "2027-01-01", null);
    lot("lot-late", "potato", 5000, "2027-03-01", null);

    waste.record(SHOP, "cashier", thrown("waste-it-0001", "potato", 1000));
    waste.record(SHOP, "cashier", thrown("waste-it-0001", "potato", 1000));

    assertEquals(0, stock("lot-early"));
    assertEquals(4300, stock("lot-late"));
    assertEquals(1, template.getCollection("cafe_waste").countDocuments());
    Document lot = template.getCollection("inventory").find(new Document("_id", "lot-late")).first();
    assertEquals(0, lot.getInteger("soldBaseCount"));
    assertEquals(new Decimal128(new BigDecimal("4300.0000")), lot.get("currentCount"));
  }

  @Test
  void countKeepsSalesBetweenEntryAndSave() {
    lot("lot-1", "potato", 1000, null, null);
    template.getCollection("cafe_recipes").insertOne(new Document("_id", SHOP + "|menu:chips").append("shopId", SHOP)
        .append("target", "menu:chips").append("lines", List.of(new Document("productId", "potato").append("quantity", 100))));
    int seen = (int) counts.sheet(SHOP, OWNER).getLines().get(0).getSystemStock();
    // a sale takes 100 while the owner is weighing
    template.getCollection("inventory").updateOne(new Document("_id", "lot-1"),
        new Document("$inc", new Document("currentBaseCount", -100)));

    SaveCafeStockCountRequest request = count("potato", seen, 800);
    CafeStockCountResponse saved = counts.save(SHOP, OWNER, request);
    counts.save(SHOP, OWNER, request); // double submit

    assertEquals(1000, seen);
    assertEquals(700, stock("lot-1"));
    assertEquals(200, saved.getLines().get(0).getLoss());
    assertEquals(900, saved.getLines().get(0).getSystemAtSave());
    assertEquals(1, template.getCollection("cafe_stock_counts").countDocuments());
  }

  @Test
  void aPendingBillIsNotCountedTwice() {
    lot("lot-1", "potato", 110, null, null);
    template.getCollection("cafe_recipes").insertOne(new Document("_id", SHOP + "|menu:chips").append("shopId", SHOP)
        .append("target", "menu:chips").append("lines", List.of(new Document("productId", "potato").append("quantity", 10))));
    template.getCollection("cafe_recipe_cutoffs").insertOne(new Document("_id", SHOP).append("shopId", SHOP)
        .append("firstRecipeAt", Date.from(Instant.now().minusSeconds(3600))));
    // sold, but its recipe use has not run yet: the shelf already holds 100
    template.getCollection("purchases").insertOne(new Document("_id", "bill-1").append("shopId", SHOP)
        .append("status", "COMPLETED").append("soldAt", Date.from(Instant.now().minusSeconds(60)))
        .append("items", List.of(new Document("sellableRef", "menu:chips").append("sellMode", "menu")
            .append("quantity", new Decimal128(BigDecimal.ONE)))));

    int seen = (int) counts.sheet(SHOP, OWNER).getLines().get(0).getSystemStock();
    counts.save(SHOP, OWNER, count("potato", seen, 100));
    deduction.catchUp(SHOP); // the next bill's catch-up finds nothing left to take

    assertEquals(100, seen);
    assertEquals(100, stock("lot-1"));
  }

  @Test
  void foundExtraGoesToTheLotOnTheShelf() {
    lot("lot-empty", "potato", 0, "2026-12-30", null);
    lot("lot-shelf", "potato", 500, "2027-02-01", null);

    CafeStockCountResponse saved = counts.save(SHOP, OWNER, count("potato", 500, 700));

    assertEquals(0, stock("lot-empty"));
    assertEquals(700, stock("lot-shelf"));
    assertEquals(-200, saved.getLines().get(0).getLoss());
  }

  @Test
  void reportBetweenTwoCounts() throws InterruptedException {
    lot("lot-old", "potato", 1000, null, Instant.parse("2026-11-01T00:00:00Z"));
    CafeStockCountResponse opening = counts.save(SHOP, OWNER, count("potato", 1000, 1000));
    tick();
    lot("lot-new", "potato", 5000, null, Instant.now());
    template.getCollection("cafe_recipe_consumptions").insertOne(new Document("_id", "bill-1").append("shopId", SHOP)
        .append("soldAt", Date.from(Instant.now()))
        .append("lines", List.of(new Document("productId", "potato").append("expected", 3000).append("deducted", 3000)
            .append("shortfall", 0), new Document("productId", "milk").append("expected", 99))));
    template.getCollection("inventory").updateOne(new Document("_id", "lot-old"),
        new Document("$inc", new Document("currentBaseCount", -1000)));
    template.getCollection("inventory").updateOne(new Document("_id", "lot-new"),
        new Document("$inc", new Document("currentBaseCount", -2000)));
    waste.record(SHOP, "cashier", thrown("waste-it-0002", "potato", 500));
    tick();
    // shelf: 2500 by the system, 2300 weighed
    CafeStockCountResponse closing = counts.save(SHOP, OWNER, count("potato", 2500, 2300));
    tick();
    waste.record(SHOP, "cashier", thrown("waste-it-0003", "potato", 50)); // after the closing count

    CafeStockReportResponse report = counts.report(SHOP, OWNER, opening.getId(), closing.getId());

    assertEquals(1, report.getLines().size());
    CafeStockReportResponse.Line potato = report.getLines().get(0);
    assertEquals(1000, potato.getOpeningCounted());
    assertEquals(2300, potato.getClosingCounted());
    assertEquals(5000, potato.getReceived());
    assertEquals(3000, potato.getRecipeEstimate());
    assertEquals(500, potato.getThrownAway());
    assertEquals(200, potato.getLoss());
  }

  @Test
  void aFailureMidwayLeavesNothing() {
    lot("lot-milk", "milk", 1000, null, null);
    // a display count stored as text: its $inc fails after the milk lot was already written
    template.getCollection("inventory").insertOne(new Document("_id", "lot-potato").append("shopId", SHOP)
        .append("productId", "potato").append("currentBaseCount", 500).append("currentCount", "500"));
    SaveCafeStockCountRequest request = count("milk", 1000, 900, "potato", 500, 400);

    assertThrows(RuntimeException.class, () -> counts.save(SHOP, OWNER, request));

    Document stored = template.getCollection("cafe_stock_counts").find().first();
    if (transactions) {
      assertEquals(1000, stock("lot-milk"), "rolled back");
      assertEquals(500, stock("lot-potato"));
      assertNull(stored);
    } else {
      // no transaction: the record went first, so a repeat never applies twice
      assertNotNull(stored);
      assertEquals(900, stock("lot-milk"));
      counts.save(SHOP, OWNER, request);
      assertEquals(900, stock("lot-milk"));
    }
  }
}
