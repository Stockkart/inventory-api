package com.inventory.product.service.vertical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.ref.SellableRef;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.rest.dto.request.CafeRecipeSuggestionActionRequest;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse.Suggestion;
import com.inventory.product.service.PurchaseSuggestionQueries;
import com.inventory.product.service.PurchaseSuggestionQueries.LotSales;
import com.inventory.product.service.PurchaseSuggestionQueries.Usage;
import com.inventory.user.api.ShopPermissions;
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
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

/**
 * Restock usage and recipe suggestions against a real MongoDB: every aggregation reads the stored
 * shapes (Part 3 consumption, Part 4 waste and counts, bills, refunds, vendor returns, corrections).
 *
 * <pre>
 *   mvn -pl core/product -am test -Dtest=CafeRestockSuggestionsIT -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/sk_restock_it
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeRestockSuggestionsIT {

  static final String SHOP = "shop-it";
  static final String OTHER = "other-shop";
  static final String OWNER = "owner-it";
  static final String HALF = "menu:pizza@half";
  static final String FULL = "menu:pizza@full";

  private static MongoClient client;
  private static MongoTemplate template;
  private static PurchaseSuggestionQueries queries;
  private static CafeRecipeSuggestionService service;
  private Instant now;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    template = new MongoTemplate(new SimpleMongoClientDatabaseFactory(client, db));
    queries = new PurchaseSuggestionQueries(template, mock(ProductRepository.class));
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasManagerAccess(anyString(), anyString())).thenReturn(true);
    CafeRecipeService recipes = mock(CafeRecipeService.class);
    when(recipes.loadMenu(anyString())).thenReturn(CafeRecipeTargetsTest.menu());
    // stands in for the real save: writes the lines and the time, as it does
    when(recipes.save(eq(SHOP), eq(OWNER), any())).thenAnswer(c -> {
      SaveCafeRecipeRequest r = c.getArgument(2);
      List<Document> lines = new ArrayList<>();
      r.getLines().forEach(l -> lines.add(new Document("productId", l.getProductId())
          .append("quantity", l.getQuantity().intValueExact())));
      template.getCollection("cafe_recipes").updateOne(new Document("_id", SHOP + "|" + r.getTarget()),
          new Document("$set", new Document("lines", lines).append("updatedAt", new Date())));
      return null;
    });
    service = new CafeRecipeSuggestionService(new CafeRecipeSuggestionReads(template, queries), recipes, permissions);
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
    now = Instant.now();
    insert("shops", new Document("_id", SHOP).append("verticalId", "cafe"));
  }

  private Date ago(int days) {
    return Date.from(now.minus(Duration.ofDays(days)));
  }

  private static void insert(String collection, Document d) {
    template.getCollection(collection).insertOne(d);
  }

  @Test
  void restockUsageReadsConsumptionWasteAndCounts() {
    insert("cafe_recipe_consumptions", new Document("_id", "b1").append("shopId", SHOP).append("soldAt", ago(5))
        .append("lots", List.of(new Document("lotId", "lot1").append("productId", "potato").append("quantity", 300))));
    insert("cafe_recipe_consumptions", new Document("_id", "b2").append("shopId", OTHER).append("soldAt", ago(5))
        .append("lots", List.of(new Document("lotId", "lot1").append("productId", "potato").append("quantity", 999))));
    insert("cafe_waste", new Document("_id", "w1").append("shopId", SHOP).append("createdAt", ago(40))
        .append("productId", "potato").append("quantity", 250)
        .append("lots", List.of(new Document("lotId", "lot1").append("change", -200))));
    insert("cafe_stock_counts", new Document("_id", "c1").append("shopId", SHOP).append("countedAt", ago(3))
        .append("lines", List.of(new Document("productId", "potato").append("applied", -50)
            .append("lots", List.of(new Document("lotId", "lot1").append("change", -50))))));

    List<Instant> blockStarts = new ArrayList<>();
    for (int i = 1; i <= 3; i++) {
      blockStarts.add(now.minus(Duration.ofDays(30L * i)));
    }
    Usage usage = queries.usage(SHOP, blockStarts, now, now.minus(Duration.ofDays(180)));

    LotSales lot = usage.byLot().get("lot1");
    assertThat(lot.byBlock()).containsExactly(300, 200, 0); // deducted only, other shop left out
    assertThat(lot.byWeek()[0]).isEqualTo(300);
    assertThat(lot.byWeek()[5]).isEqualTo(200);
    assertThat(lot.lastSoldAt()).isEqualTo(ago(5).toInstant());
    assertThat(usage.counts()).singleElement().satisfies(c -> {
      assertThat(c.productId()).isEqualTo("potato");
      assertThat(c.loss()).isEqualTo(50);
      assertThat(c.lotIds()).containsExactly("lot1");
    });
  }

  /** Potato: counted 5000 then 1000, 8000 received, every other movement once; recipes asked 8000. */
  private void potatoWindow() {
    insert("product", new Document("_id", "potato").append("shopId", SHOP).append("name", "Potato")
        .append("baseUnit", "GMS"));
    insert("cafe_recipe_cutoffs", new Document("_id", SHOP).append("shopId", SHOP).append("firstRecipeAt", ago(60)));
    insert("cafe_recipes", new Document("_id", SHOP + "|" + HALF).append("shopId", SHOP).append("target", HALF)
        .append("noIngredients", false).append("updatedAt", ago(40))
        .append("lines", List.of(new Document("productId", "potato").append("quantity", 200))));
    insert("cafe_stock_counts", new Document("_id", "c1").append("shopId", SHOP).append("countedAt", ago(20))
        .append("lines", List.of(new Document("productId", "potato").append("counted", 5000)
            .append("systemAtEntry", 5000).append("systemAtSave", 5000).append("applied", 0))));
    insert("cafe_stock_counts", new Document("_id", "c2").append("shopId", SHOP).append("countedAt", ago(2))
        .append("lines", List.of(new Document("productId", "potato").append("counted", 1000)
            .append("systemAtEntry", 1000).append("systemAtSave", 1000).append("applied", 0))));
    // received in the window, and one before it
    insert("inventory", new Document("_id", "lotA").append("shopId", SHOP).append("productId", "potato")
        .append("receivedBaseCount", 8000).append("receivedDate", ago(10)).append("currentBaseCount", 0));
    insert("inventory", new Document("_id", "lotOld").append("shopId", SHOP).append("productId", "potato")
        .append("receivedBaseCount", 9999).append("receivedDate", ago(60)).append("currentBaseCount", 0));
    // 40 plates in two bills, deducted; one more after the closing count
    for (int[] bill : new int[][] {{15, 20}, {14, 20}, {1, 30}}) {
      insert("purchases", new Document("_id", new ObjectId()).append("shopId", SHOP).append("status", "COMPLETED")
          .append("soldAt", ago(bill[0])).append("stockDeducted", true)
          .append("items", List.of(new Document("sellMode", "menu").append("sellableRef", HALF)
              .append("quantity", new Decimal128(BigDecimal.valueOf(bill[1]))))));
    }
    insert("cafe_recipe_consumptions", new Document("_id", "b1").append("shopId", SHOP).append("soldAt", ago(15))
        .append("lines", List.of(new Document("productId", "potato").append("expected", 8000)
            .append("deducted", 7000).append("shortfall", 1000)))
        .append("missingTargets", List.of()));
    // sold 500 directly, 100 brought back into stock
    ObjectId sale = new ObjectId();
    String lotRef = SellableRef.inventory("lotA").encode();
    insert("purchases", new Document("_id", sale).append("shopId", SHOP).append("status", "COMPLETED")
        .append("soldAt", ago(13)).append("items", List.of(new Document("sellMode", "sku").append("stockRef", lotRef)
            .append("sellableRef", lotRef).append("inventoryId", "lotA").append("baseQuantity", 500)
            .append("quantity", new Decimal128(BigDecimal.valueOf(500))))));
    insert("refunds", new Document("shopId", SHOP).append("purchaseId", sale.toHexString()).append("createdAt", ago(12))
        .append("refundedItems", List.of(new Document("inventoryId", "lotA").append("quantity", 100))));
    insert("cafe_waste", new Document("_id", "w1").append("shopId", SHOP).append("createdAt", ago(12))
        .append("productId", "potato").append("quantity", 300).append("deducted", 300));
    insert("vendor_purchase_returns", new Document("shopId", SHOP).append("createdAt", ago(11))
        .append("items", List.of(new Document("inventoryId", "lotA").append("baseQuantityReturned", 200))));
    insert("inventory_corrections", new Document("shopId", SHOP).append("lines", List.of(
        new Document("inventoryId", "lotA").append("status", "APPROVED").append("processedAt", ago(9))
            .append("previousCurrentBaseCount", 1000).append("requestedCurrentBaseCount", 1100),
        new Document("inventoryId", "lotA").append("status", "REJECTED").append("processedAt", ago(9))
            .append("previousCurrentBaseCount", 0).append("requestedCurrentBaseCount", 5000))));
  }

  private static CafeRecipeSuggestionActionRequest action(String countId, String target) {
    CafeRecipeSuggestionActionRequest r = new CafeRecipeSuggestionActionRequest();
    r.setCountId(countId);
    r.setTarget(target);
    r.setProductId("potato");
    return r;
  }

  @Test
  void suggestionFiguresFromEverySource() {
    potatoWindow();

    List<Suggestion> out = service.list(SHOP, OWNER).getSuggestions();

    // 5000 + 8000 received + 100 corrected - 1000 - 300 thrown - (500 - 100) sold - 200 returned to vendor
    assertThat(out).singleElement().satisfies(s -> {
      assertThat(s.getRealUse()).isEqualTo(11200);
      assertThat(s.getExpected()).isEqualTo(8000);
      assertThat(s.getRatio()).isEqualTo(1.4);
      assertThat(s.getPlates()).isEqualTo(40);
      assertThat(s.getLines()).singleElement().satisfies(l -> {
        assertThat(l.getCurrent()).isEqualTo(200);
        assertThat(l.getSuggested()).isEqualTo(280);
      });
    });
    assertThat(service.list(OTHER, OWNER).getSuggestions()).isEmpty();
  }

  @Test
  void salesBetweenEntryAndSaveOfTheClosingCountAreInRealUse() {
    potatoWindow();
    // typed 1000 against 1400 on the sheet; 400 g of recipe use was taken before the save
    template.getCollection("cafe_stock_counts").updateOne(new Document("_id", "c2"), new Document("$set",
        new Document("lines.0.systemAtEntry", 1400).append("lines.0.systemAtSave", 1000)
            .append("lines.0.applied", -400)));
    insert("cafe_recipe_consumptions", new Document("_id", "b2").append("shopId", SHOP)
        .append("soldAt", Date.from(now.minus(Duration.ofDays(2)).minus(Duration.ofHours(1))))
        .append("lines", List.of(new Document("productId", "potato").append("expected", 400)
            .append("deducted", 400).append("shortfall", 0))));

    Suggestion s = service.list(SHOP, OWNER).getSuggestions().get(0);

    assertThat(s.getRealUse()).isEqualTo(11600); // closing figure is 600, the stock right after the save
    assertThat(s.getExpected()).isEqualTo(8400);
  }

  @Test
  void missingRecipeInTheWindowBlocks() {
    potatoWindow();
    insert("cafe_recipe_consumptions", new Document("_id", "b9").append("shopId", SHOP).append("soldAt", ago(8))
        .append("lines", List.of()).append("missingTargets", List.of("menu:chai")));

    assertThat(service.list(SHOP, OWNER).getSuggestions()).isEmpty();
  }

  @Test
  void anUndeductedBillBlocks() {
    potatoWindow();
    insert("purchases", new Document("_id", new ObjectId()).append("shopId", SHOP).append("status", "COMPLETED")
        .append("soldAt", ago(7)).append("items", List.of(new Document("sellMode", "menu").append("sellableRef", "menu:chai")
            .append("quantity", new Decimal128(BigDecimal.ONE)))));

    assertThat(service.list(SHOP, OWNER).getSuggestions()).isEmpty();
  }

  @Test
  void acceptThenIgnore() {
    potatoWindow();
    insert("cafe_recipes", new Document("_id", SHOP + "|" + FULL).append("shopId", SHOP).append("target", FULL)
        .append("noIngredients", false).append("updatedAt", ago(40))
        .append("lines", List.of(new Document("productId", "potato").append("quantity", 300))));
    assertThat(service.list(SHOP, OWNER).getSuggestions().get(0).getLines()).hasSize(2);

    service.accept(SHOP, OWNER, action("c2", HALF));

    Document half = template.getCollection("cafe_recipes").find(new Document("_id", SHOP + "|" + HALF)).first();
    assertThat(half.getList("lines", Document.class).get(0).getInteger("quantity")).isEqualTo(280);
    assertThat(service.list(SHOP, OWNER).getSuggestions().get(0).getLines())
        .singleElement().satisfies(l -> assertThat(l.getTarget()).isEqualTo(FULL));

    service.ignore(SHOP, OWNER, action("c2", FULL));

    assertThat(service.list(SHOP, OWNER).getSuggestions()).isEmpty();
    Document full = template.getCollection("cafe_recipes").find(new Document("_id", SHOP + "|" + FULL)).first();
    assertThat(full.getList("lines", Document.class).get(0).getInteger("quantity")).isEqualTo(300);
    assertThat(template.getCollection("cafe_recipe_suggestion_marks").countDocuments(new Document("shopId", SHOP)))
        .isEqualTo(2);
  }
}
