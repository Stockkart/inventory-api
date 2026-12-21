package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.inventory.product.rest.dto.response.GettingStartedResponse;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.service.api.ShopTeamImpl;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.Date;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * guided-tour R5.2 against a real MongoDB: each row of the "Get started" card turns true on the
 * document that should turn it, and on nothing else (other shops, open carts, ended memberships,
 * answered invitations).
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 127.0.0.1:27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/product -am test -Dtest='GettingStartedIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/stockkart_test
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class GettingStartedIT {

  private static final String SHOP = "shop-new";
  private static final String OTHER_SHOP = "shop-busy";
  private static final String OWNER = "owner-1";

  private static MongoClient client;
  private static MongoTemplate template;
  private static GettingStartedService service;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    template = new MongoTemplate(client, db);
    MongoRepositoryFactory repos = new MongoRepositoryFactory(template);
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasOwnerAccess(anyString(), anyString())).thenReturn(true);
    service = new GettingStartedService();
    ReflectionTestUtils.setField(service, "shopPermissions", permissions);
    ReflectionTestUtils.setField(service, "shopTeam", new ShopTeamImpl(
        repos.getRepository(UserShopMembershipRepository.class), repos.getRepository(InvitationRepository.class),
        null)); // names are not read here
    ReflectionTestUtils.setField(service, "productRepository", repos.getRepository(ProductRepository.class));
    ReflectionTestUtils.setField(service, "purchaseRepository", repos.getRepository(PurchaseRepository.class));
    ReflectionTestUtils.setField(service, "invoiceSettingsRepository",
        repos.getRepository(ShopInvoiceSettingsRepository.class));
  }

  @AfterAll
  static void close() {
    if (client != null) {
      client.close();
    }
  }

  @BeforeEach
  void seed() {
    template.getDb().drop();
    // A busy neighbour: none of this may leak into the new shop's answers.
    insert("product", new Document("shopId", OTHER_SHOP).append("name", "Dolo 650"));
    insert("purchases", new Document("shopId", OTHER_SHOP).append("status", "COMPLETED").append("soldAt", new Date()));
    insert("shop_invoice_settings", new Document("shopId", OTHER_SHOP));
    insert("user_shop_memberships", member(OTHER_SHOP, "owner-2", "OWNER", true));
    insert("user_shop_memberships", member(OTHER_SHOP, "cashier-2", "INVITED", true));
    insert("invitations", new Document("shopId", OTHER_SHOP).append("status", "PENDING"));
    // The new shop: its owner only.
    insert("user_shop_memberships", member(SHOP, OWNER, "OWNER", true));
  }

  private static void insert(String collection, Document doc) {
    template.getDb().getCollection(collection).insertOne(doc.append("_id", new ObjectId()));
  }

  private static Document member(String shopId, String userId, String relationship, boolean active) {
    return new Document("shopId", shopId).append("userId", userId).append("relationship", relationship)
        .append("role", "OWNER".equals(relationship) ? "OWNER" : "CASHIER").append("active", active);
  }

  @Test
  void aNewShopHasNothingDoneAndTheBusyOneHasEverything() {
    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(false, false, false, false));
    assertThat(service.status(OTHER_SHOP, "owner-2")).isEqualTo(new GettingStartedResponse(true, true, true, true));
  }

  @Test
  void aProductTicksTheFirstRowOnly() {
    insert("product", new Document("shopId", SHOP).append("name", "Cricket bat"));

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(true, false, false, false));
  }

  @Test
  void onlyACompletedSaleTicksTheSecondRow() {
    insert("purchases", new Document("shopId", SHOP).append("status", "CREATED"));
    insert("purchases", new Document("shopId", SHOP).append("status", "CANCELLED"));
    assertThat(service.status(SHOP, OWNER).isHasSale()).isFalse();

    insert("purchases", new Document("shopId", SHOP).append("status", "COMPLETED").append("soldAt", new Date()));

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(false, true, false, false));
  }

  @Test
  void savedInvoiceSettingsTickTheThirdRow() {
    insert("shop_invoice_settings", new Document("shopId", SHOP));

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(false, false, true, false));
  }

  @Test
  void anotherActiveMemberTicksTheFourthRowButAnEndedOneDoesNot() {
    insert("user_shop_memberships", member(SHOP, "left-1", "INVITED", false));
    assertThat(service.status(SHOP, OWNER).isHasStaff()).isFalse();

    insert("user_shop_memberships", member(SHOP, "cashier-1", "INVITED", true));

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(false, false, false, true));
  }

  @Test
  void aWaitingInvitationTicksTheFourthRowButAnAnsweredOneDoesNot() {
    insert("invitations", new Document("shopId", SHOP).append("status", "REJECTED"));
    insert("invitations", new Document("shopId", SHOP).append("status", "EXPIRED"));
    assertThat(service.status(SHOP, OWNER).isHasStaff()).isFalse();

    insert("invitations", new Document("shopId", SHOP).append("status", "PENDING"));

    assertThat(service.status(SHOP, OWNER).isHasStaff()).isTrue();
  }
}
