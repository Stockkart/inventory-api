package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * The bestseller aggregation against a real MongoDB.
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/product -am test -Dtest='CafeBestsellersIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/cafe_bestsellers_it
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeBestsellersIT {

  private static final String SHOP = "shop-1";
  private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

  private static MongoClient client;
  private static MongoTemplate template;
  private static CafeBestsellers bestsellers;

  @BeforeAll
  static void seed() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    template = new MongoTemplate(client, db);
    template.getDb().drop();
    bestsellers = new CafeBestsellers(template);

    Instant recent = NOW.minus(Duration.ofDays(5));
    template
        .getCollection("purchases")
        .insertMany(
            List.of(
                // x sold as the dish twice and as a half portion twice: one dish, 4 plates
                bill(SHOP, "COMPLETED", recent, line("menu:x", 2), line("menu:x@half", 2)),
                // stock lines are not dishes
                bill(SHOP, "COMPLETED", recent, line("inventory:lot-1", 9), line("menu:y", "1")),
                // 31 days old
                bill(SHOP, "COMPLETED", NOW.minus(Duration.ofDays(31)), line("menu:z", 7)),
                // not completed
                bill(SHOP, "CREATED", recent, line("menu:w", 8)),
                // another shop
                bill("other", "COMPLETED", recent, line("menu:x", 50))));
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

  @Test
  void halfAndFullCountAsOneDish() {
    Map<String, Long> plates = bestsellers.platesByMenuItem(SHOP, NOW);

    assertEquals(4L, plates.get("x"));
  }

  @Test
  void onlyCompletedSalesInTheLast30DaysCount() {
    Map<String, Long> plates = bestsellers.platesByMenuItem(SHOP, NOW);

    assertFalse(plates.containsKey("z"), "a 31-day-old sale is outside the window");
    assertFalse(plates.containsKey("w"), "a CREATED cart is not a sale");
    assertEquals(1L, plates.get("y"));
  }

  @Test
  void stockLinesAreIgnored() {
    Map<String, Long> plates = bestsellers.platesByMenuItem(SHOP, NOW);

    assertFalse(plates.keySet().stream().anyMatch(id -> id.startsWith("lot")));
    assertEquals(2, plates.size());
  }

  private static Document bill(String shopId, String status, Instant soldAt, Document... items) {
    return new Document("shopId", shopId)
        .append("status", status)
        .append("soldAt", Date.from(soldAt))
        .append("items", List.of(items));
  }

  private static Document line(String sellableRef, int quantity) {
    return new Document("sellableRef", sellableRef).append("quantity", quantity);
  }

  /** Production stores quantities as decimals (a string or Decimal128), not always as numbers. */
  private static Document line(String sellableRef, String quantity) {
    return new Document("sellableRef", sellableRef)
        .append("quantity", new org.bson.types.Decimal128(new java.math.BigDecimal(quantity)));
  }
}
