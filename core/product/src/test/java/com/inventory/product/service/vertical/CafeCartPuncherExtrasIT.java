package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.pluginengine.kot.CafeOrderType;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * The punch pipeline against a real MongoDB: each delta carries the names of the line's extras, and
 * a line without extras carries an empty list.
 *
 * <pre>mvn -pl core/product -am test -Dtest=CafeCartPuncherExtrasIT -Dsurefire.failIfNoSpecifiedTests=false
 *     -Dstockkart.test.mongo.uri=mongodb://localhost:27018/punch_extras_it</pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeCartPuncherExtrasIT {

  private static MongoClient client;
  private static MongoTemplate template;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0]);
    template.getDb().drop();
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
  void theDeltaCarriesTheExtraNamesInOrder() {
    template
        .getCollection("purchases")
        .insertOne(
            new Document("_id", "p1")
                .append("shopId", "s1")
                .append(
                    "items",
                    List.of(
                        new Document("sellableRef", "menu:m1@~crust=thin~top=paneer")
                            .append("name", "Pizza")
                            .append("department", "KITCHEN")
                            .append("baseQuantity", 1)
                            .append(
                                "extras",
                                List.of(
                                    new Document("name", "Thin crust").append("price", 0),
                                    new Document("name", "Paneer").append("price", 40))),
                        new Document("sellableRef", "menu:m2")
                            .append("name", "Tea")
                            .append("baseQuantity", 2))));

    new CafeCartPuncher(template).claimAndReconcile("s1", "p1", "punch-1", "key-1", "u1", CafeOrderType.DINE_IN);

    Document stored = template.getCollection("purchases").find(new Document("_id", "p1")).first();
    List<Document> deltas =
        stored.getList("cafeKotPunches", Document.class).get(0).getList("deltas", Document.class);
    assertEquals(List.of("Thin crust", "Paneer"), deltas.get(0).getList("extras", String.class));
    assertEquals(List.of(), deltas.get(1).getList("extras", String.class));
  }
}
