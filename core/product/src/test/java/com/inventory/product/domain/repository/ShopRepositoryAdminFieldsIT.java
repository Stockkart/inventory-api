package com.inventory.product.domain.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.inventory.product.domain.model.Shop;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * The admin-audit shop projections against a real MongoDB: the plan expiry is stored as {@code
 * expiryDate} and must come back on {@code planExpiryDate}. Runs only with {@code
 * -Dstockkart.test.mongo.uri=mongodb://host/db}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class ShopRepositoryAdminFieldsIT {

  private static MongoClient client;
  private static MongoTemplate template;
  private static ShopRepository repository;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, uri.substring(uri.lastIndexOf('/') + 1));
    template.dropCollection(Shop.class);
    repository = new MongoRepositoryFactory(template).getRepository(ShopRepository.class);
  }

  @AfterAll
  static void close() {
    template.dropCollection(Shop.class);
    client.close();
  }

  @Test
  void projectionReturnsStoredPlanExpiry() {
    Instant expiry = Instant.parse("2027-01-01T00:00:00Z");
    Shop shop = new Shop();
    shop.setShopId("it-admin-shop");
    shop.setName("Kuber");
    shop.setStatus("APPROVED");
    shop.setActive(true);
    shop.setPlanId("plan-1");
    shop.setPlanExpiryDate(expiry);
    shop.setGstinNo("27ABCDE1234F1Z5");
    template.save(shop);

    for (List<Shop> read : List.of(repository.findAdminFields(), repository.findAdminFieldsApprovedActive())) {
      assertEquals(1, read.size());
      assertEquals(expiry, read.get(0).getPlanExpiryDate());
      assertEquals("plan-1", read.get(0).getPlanId());
      assertEquals("APPROVED", read.get(0).getStatus());
      assertNull(read.get(0).getGstinNo());
    }
  }
}
