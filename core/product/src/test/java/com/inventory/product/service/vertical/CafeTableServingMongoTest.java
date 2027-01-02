package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * Served and "Not served yet" against a real MongoDB (localhost:27017, throwaway database;
 * skipped when none answers), cafe-dine-in-ux F3, F4: which rounds and orders one press marks,
 * that a retry marks nothing again, and that undo takes back exactly the last press.
 */
class CafeTableServingMongoTest {

  private static final String SHOP = "shop-1";

  private MongoClient client;
  private String dbName;
  private MongoTemplate template;
  private CafeTableServing serving;

  @BeforeEach
  void connect() {
    MongoClient probe = null;
    try {
      probe = MongoClients.create("mongodb://localhost:27017/?serverSelectionTimeoutMS=800&connectTimeoutMS=800");
      probe.getDatabase("admin").runCommand(new Document("ping", 1));
    } catch (RuntimeException e) {
      if (probe != null) {
        probe.close();
      }
      assumeTrue(false, "no MongoDB on localhost:27017");
    }
    client = probe;
    dbName = "sk_served_test_" + UUID.randomUUID().toString().replace("-", "");
    template = new MongoTemplate(client, dbName);
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    serving =
        new CafeTableServing(
            factory.getRepository(CafeTableGroupRepository.class),
            factory.getRepository(CafeTableOrderRepository.class),
            template);
  }

  @AfterEach
  void drop() {
    if (client != null) {
      client.getDatabase(dbName).drop();
      client.close();
    }
  }

  @Test
  void onePressServesTheBillsRoundsAndThePhoneOrdersAndUndoTakesBackOnlyTheLast() {
    group("g1", SHOP);
    bill("b1", "g1", PurchaseStatus.CREATED, punch("k1", 2), punch("k2", -1), punch("qr-p1", 1), punch("k3", 1));
    bill("paid", "g1", PurchaseStatus.COMPLETED, punch("k9", 1));
    order("o1", "g1", "b1", null);
    order("delivered", "g1", "b1", Instant.parse("2026-01-01T00:00:00Z"));
    order("other", "g2", "b2", null);

    CafeServedResponse first = serving.served(SHOP, "u1", "g1", "key-1");

    assertEquals(3, first.rounds(), "k1, k3 and the paid bill's k9; not the cancel, not the phone round");
    assertEquals(1, first.orders());
    assertNotNull(first.servedAt());
    assertEquals(0, CafeTableServing.roundsInKitchen(bill("b1")));
    assertEquals(first.servedAt(), bill("b1").getCafeKotPunches().get(0).getServedAt());
    assertEquals("u1", bill("b1").getCafeKotPunches().get(0).getServedBy());
    assertEquals(first.servedAt(), order("o1").getDeliveredAt());
    assertNull(order("other").getDeliveredAt(), "another party's order");
    assertEquals(
        first.servedAt(),
        bill("paid").getCafeKotPunches().get(0).getServedAt(),
        "a paid bill keeps its table until Served, so its rounds are marked too (G1)");
    assertEquals(first.servedAt(), group("g1").getServedAt());

    // A new round after serving is with the kitchen again; a retry of the first press does not mark it.
    template.updateFirst(
        Query.query(Criteria.where("_id").is("b1")), new Update().push("cafeKotPunches", punch("k4", 1)), Purchase.class);
    assertEquals(new CafeServedResponse("g1", first.servedAt(), 0, 0), serving.served(SHOP, "u1", "g1", "key-1"));
    assertEquals(1, CafeTableServing.roundsInKitchen(bill("b1")));

    CafeServedResponse second = serving.served(SHOP, "u2", "g1", "key-2");
    assertEquals(1, second.rounds());
    assertEquals(0, second.orders());

    CafeServedResponse undo = serving.notServed(SHOP, "g1", "undo-1");
    assertEquals(new CafeServedResponse("g1", null, 1, 0), undo);
    List<CafeKotPunch> punches = bill("b1").getCafeKotPunches();
    assertNull(punches.get(4).getServedAt(), "k4 is in the kitchen again");
    assertNull(punches.get(4).getServedBy());
    assertEquals(first.servedAt(), punches.get(0).getServedAt(), "the first press stays");
    assertNotNull(order("o1").getDeliveredAt());
    assertNull(group("g1").getServedAt());

    // A retry of the undo is fine; a second undo has nothing left to take back.
    assertEquals(new CafeServedResponse("g1", null, 0, 0), serving.notServed(SHOP, "g1", "undo-1"));
    assertThrows(ValidationException.class, () -> serving.notServed(SHOP, "g1", "undo-2"));
  }

  @Test
  void undoBringsBackAPhoneOrderTheLastPressDelivered() {
    group("g1", SHOP);
    order("o1", "g1", "own-bill", null);

    CafeServedResponse press = serving.served(SHOP, "u1", "g1", "key-1");
    assertEquals(new CafeServedResponse("g1", press.servedAt(), 0, 1), press);

    assertEquals(1, serving.notServed(SHOP, "g1", "undo-1").orders());
    assertNull(order("o1").getDeliveredAt());
  }

  @Test
  void anotherShopsPartyIsNotFound() {
    group("g1", "shop-2");
    bill("b1", "g1", PurchaseStatus.CREATED, punch("k1", 1));

    assertThrows(ResourceNotFoundException.class, () -> serving.served(SHOP, "u1", "g1", "key-1"));
    assertNull(bill("b1").getCafeKotPunches().get(0).getServedAt());
  }

  /** The board's one bill read (cafe-dine-in-ux G1, G3), against a real Mongo. */
  @Test
  void theBillReadBringsOpenBillsAndEveryBillPaidToday() {
    Instant dayStart = Instant.now().minusSeconds(3600);
    bill("created", "g1", PurchaseStatus.CREATED);
    bill("pending", "g2", PurchaseStatus.PENDING);
    paidBill("paidOut", "g3", Instant.now(), punch("k1", 1));
    CafeKotPunch served = punch("k2", 1);
    served.setServedAt(Instant.now());
    paidBill("paidServed", "g4", Instant.now(), served);
    paidBill("paidNothingSent", "g5", Instant.now());
    paidBill("paidYesterday", "g6", dayStart.minusSeconds(60), punch("k3", 1));
    paidBill("paidPhone", "g7", Instant.now(), punch("qr-p1", 1));
    bill("cancelled", "g8", PurchaseStatus.CANCELLED, punch("k4", 1));
    Purchase noTable = new Purchase();
    noTable.setId("noTable");
    noTable.setShopId(SHOP);
    noTable.setStatus(PurchaseStatus.CREATED);
    template.insert(noTable);

    List<String> found =
        new MongoRepositoryFactory(template).getRepository(PurchaseRepository.class)
            .findCafeTableBillsHolding(SHOP, dayStart).stream()
            .map(Purchase::getId)
            .sorted()
            .toList();

    // Served or not, a bill paid today keeps its table until Free table (owner, 1 Jan 2027).
    assertEquals(
        List.of("created", "paidNothingSent", "paidOut", "paidPhone", "paidServed", "pending"), found);
  }

  private void paidBill(String id, String groupId, Instant soldAt, CafeKotPunch... punches) {
    bill(id, groupId, PurchaseStatus.COMPLETED, punches);
    template.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("soldAt", soldAt), Purchase.class);
  }

  private void group(String id, String shopId) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(shopId);
    g.setTableId("t1");
    g.setGroupSecret(UUID.randomUUID().toString());
    g.setCreatedAt(Instant.now());
    template.insert(g);
  }

  private CafeTableGroup group(String id) {
    return template.findById(id, CafeTableGroup.class);
  }

  private void bill(String id, String groupId, PurchaseStatus status, CafeKotPunch... punches) {
    Purchase p = new Purchase();
    p.setId(id);
    p.setShopId(SHOP);
    p.setCafeTableGroupId(groupId);
    p.setStatus(status);
    p.setCafeKotPunches(new ArrayList<>(List.of(punches)));
    template.insert(p);
  }

  private Purchase bill(String id) {
    return template.findById(id, Purchase.class);
  }

  private void order(String id, String groupId, String purchaseId, Instant deliveredAt) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setGroupId(groupId);
    o.setStatus(CafeTableOrderStatus.SENT);
    o.setPurchaseId(purchaseId);
    o.setDeliveredAt(deliveredAt);
    o.setCreatedAt(Instant.now());
    template.insert(o);
  }

  private CafeTableOrder order(String id) {
    return template.findById(id, CafeTableOrder.class);
  }

  private static CafeKotPunch punch(String key, int quantity) {
    return CafeTableServingTest.punch(key, quantity);
  }
}
