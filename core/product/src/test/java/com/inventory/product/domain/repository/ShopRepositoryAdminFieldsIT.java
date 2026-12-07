package com.inventory.product.domain.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.inventory.product.domain.model.Shop;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * The admin-audit shop projections against a real MongoDB: the plan expiry is stored as {@code
 * expiryDate} and must come back on {@code planExpiryDate}. Runs only with {@code
 * -Dstockkart.test.mongo.uri=mongodb://host/db}. Must point at a throwaway Mongo whose database name
 * contains "test"; it refuses to run otherwise and only deletes the document it inserted.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class ShopRepositoryAdminFieldsIT {

  private static final String SHOP_ID = "it-admin-shop-" + UUID.randomUUID();

  private static MongoClient client;
  private static MongoTemplate template;
  private static ShopRepository repository;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    String database = new ConnectionString(uri).getDatabase();
    assumeTrue(database != null && database.toLowerCase(Locale.ROOT).contains("test"),
        "refusing to write to database '" + database + "': its name must contain 'test'");
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, database);
    repository = new MongoRepositoryFactory(template).getRepository(ShopRepository.class);
  }

  @AfterAll
  static void close() {
    if (client != null) {
      template.remove(Query.query(Criteria.where("_id").is(SHOP_ID)), Shop.class);
      client.close();
    }
  }

  @Test
  void projectionReturnsStoredPlanExpiry() {
    Instant expiry = Instant.parse("2027-01-01T00:00:00Z");
    Shop shop = new Shop();
    shop.setShopId(SHOP_ID);
    shop.setName("Kuber");
    shop.setStatus("APPROVED");
    shop.setActive(true);
    shop.setPlanId("plan-1");
    shop.setPlanExpiryDate(expiry);
    shop.setGstinNo("27ABCDE1234F1Z5");
    template.save(shop);

    for (List<Shop> read : List.of(repository.findAdminFields(), repository.findAdminFieldsApprovedActive())) {
      List<Shop> mine = read.stream().filter(x -> SHOP_ID.equals(x.getShopId())).toList();
      assertEquals(1, mine.size());
      assertEquals(expiry, mine.get(0).getPlanExpiryDate());
      assertEquals("plan-1", mine.get(0).getPlanId());
      assertEquals("APPROVED", mine.get(0).getStatus());
      assertNull(mine.get(0).getGstinNo());
    }
  }
}
