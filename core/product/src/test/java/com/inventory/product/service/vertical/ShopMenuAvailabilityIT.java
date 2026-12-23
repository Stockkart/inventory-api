package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.MenuAvailabilityRequest;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * The array-filter update against a real MongoDB: only the named dishes' {@code available}
 * changes, in any section, and the rest of the menu is untouched.
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/product -am test -Dtest='ShopMenuAvailabilityIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/menu_availability_it
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class ShopMenuAvailabilityIT {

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
  void onlyTheNamedDishesAvailabilityChangesAcrossSections() {
    template
        .getCollection("shop_menus")
        .insertOne(
            new Document("_id", "m1")
                .append("shopId", "s1")
                .append("verticalId", "cafe")
                .append("revision", 7)
                .append(
                    "sections",
                    List.of(
                        new Document("title", "Mains")
                            .append(
                                "items",
                                List.of(
                                    dish("naan", "Naan", 40, true), dish("dal", "Dal", 120, true))),
                        new Document("title", "Drinks")
                            .append("items", List.of(dish("tea", "Tea", 20, true))))));
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setId("m1");
    doc.setRevision(7);
    doc.setSections(List.of(section("naan", "dal"), section("tea")));
    ShopMenuRepository repository = mock(ShopMenuRepository.class);
    when(repository.findByShopIdAndVerticalId("s1", "cafe")).thenReturn(Optional.of(doc));
    ShopRepository shops = mock(ShopRepository.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById("s1")).thenReturn(Optional.of(shop));
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasAccess("s1", "u1")).thenReturn(true);
    ShopMenuAvailabilityService service =
        new ShopMenuAvailabilityService(
            template, repository, shops, mock(ShopValidator.class), permissions);

    MenuAvailabilityRequest request = new MenuAvailabilityRequest();
    request.setItems(List.of(change("naan", false), change("tea", false)));
    assertEquals(8, service.setAvailability("s1", "u1", request).getRevision());

    Document stored = template.getCollection("shop_menus").find(new Document("_id", "m1")).first();
    assertEquals(8, stored.get("revision"));
    List<Document> sections = stored.getList("sections", Document.class);
    List<Document> mains = sections.get(0).getList("items", Document.class);
    assertEquals(false, mains.get(0).get("available"));
    assertEquals(true, mains.get(1).get("available"), "dal was not named");
    assertEquals(40, mains.get(0).get("sellingPrice"), "price untouched");
    assertEquals(false, sections.get(1).getList("items", Document.class).get(0).get("available"));
    assertTrue("u1".equals(stored.get("updatedBy")));
  }

  /** Hand-edited data: a section with no items list must not stop every other change. */
  @Test
  void aSectionWithoutAnItemsListDoesNotBreakTheUpdate() {
    template.getDb().getCollection("shop_menus").drop();
    template
        .getCollection("shop_menus")
        .insertOne(
            new Document("_id", "m2")
                .append("shopId", "s2")
                .append("verticalId", "cafe")
                .append("revision", 1)
                .append(
                    "sections",
                    List.of(
                        new Document("title", "Broken"),
                        new Document("title", "Drinks")
                            .append("items", List.of(dish("tea", "Tea", 20, true))))));
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setId("m2");
    doc.setRevision(1);
    doc.setSections(List.of(section(), section("tea")));
    ShopMenuRepository repository = mock(ShopMenuRepository.class);
    when(repository.findByShopIdAndVerticalId("s2", "cafe")).thenReturn(Optional.of(doc));
    ShopRepository shops = mock(ShopRepository.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById("s2")).thenReturn(Optional.of(shop));
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasAccess("s2", "u1")).thenReturn(true);
    ShopMenuAvailabilityService service =
        new ShopMenuAvailabilityService(
            template, repository, shops, mock(ShopValidator.class), permissions);

    MenuAvailabilityRequest request = new MenuAvailabilityRequest();
    request.setItems(List.of(change("tea", false)));
    assertEquals(2, service.setAvailability("s2", "u1", request).getRevision());

    Document stored = template.getCollection("shop_menus").find(new Document("_id", "m2")).first();
    List<Document> sections = stored.getList("sections", Document.class);
    assertEquals(false, sections.get(1).getList("items", Document.class).get(0).get("available"));
  }

  private static Document dish(String id, String name, int price, boolean available) {
    return new Document("id", id)
        .append("name", name)
        .append("sellingPrice", price)
        .append("available", available);
  }

  private static MenuSection section(String... ids) {
    MenuSection section = new MenuSection();
    section.setTitle("S");
    section.setItems(
        Arrays.stream(ids)
            .map(
                id -> {
                  MenuItem item = new MenuItem();
                  item.setId(id);
                  return item;
                })
            .toList());
    return section;
  }

  private static MenuAvailabilityRequest.Change change(String id, boolean available) {
    MenuAvailabilityRequest.Change change = new MenuAvailabilityRequest.Change();
    change.setId(id);
    change.setAvailable(available);
    return change;
  }
}
