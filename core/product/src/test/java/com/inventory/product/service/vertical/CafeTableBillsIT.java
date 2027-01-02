package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Entitlements;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import com.inventory.product.service.QuotationService.BillCustomer;
import com.inventory.shopvoucher.api.ShopVouchers;
import com.inventory.user.api.CustomerDirectory;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Cashiers opening one table against a real MongoDB. Runs only with {@code
 * -Dstockkart.test.mongo.uri=…}; use a throwaway database, its cafe and {@code purchases}
 * collections are dropped.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeTableBillsIT {

  private static final String SHOP = "shop-1";

  private MongoClient client;
  private MongoTemplate template;
  private CafeTableGroupRepository groups;
  private PurchaseRepository purchases;
  private CafeTableOrderRepository orders;
  private CafeTableOccupancy occupancy;
  private CafeTableClaim claim;
  private CafeTableBills service;

  @BeforeEach
  void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0]);
    dropAll();
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    groups = factory.getRepository(CafeTableGroupRepository.class);
    purchases = factory.getRepository(PurchaseRepository.class);
    orders = factory.getRepository(CafeTableOrderRepository.class);
    occupancy = new CafeTableOccupancy(groups, orders, purchases);
    claim = new CafeTableClaim(occupancy, template);
    PurchaseMapper mapper = mock(PurchaseMapper.class);
    when(mapper.toPurchaseForCart(
            any(), any(), any(), any(), any(), any(), anyString(), anyString(), any(), any()))
        .thenAnswer(i -> bill(null, null, Instant.now()));
    QuotationCreateOrchestrator tokens = mock(QuotationCreateOrchestrator.class);
    when(tokens.allocateTokenForNewQuotation(anyString(), anyString())).thenReturn(Optional.empty());
    QuotationService quotations = mock(QuotationService.class);
    when(quotations.customerOf(anyString(), any())).thenReturn(new BillCustomer("general", null));
    when(quotations.getQuotation(anyString(), anyString(), anyString()))
        .thenAnswer(
            i -> {
              AddToCartResponse r = new AddToCartResponse();
              r.setPurchaseId(i.getArgument(0));
              return r;
            });
    service =
        new CafeTableBills(
            factory.getRepository(CafeTableRepository.class), groups,
            factory.getRepository(CafeQrSettingsRepository.class), purchases, mapper, template, occupancy,
            claim, mock(CheckoutService.class), quotations, tokens,
            mock(CustomerDirectory.class), mock(Entitlements.class), new CafeTablePrepaid(orders));

    CafeTable table = new CafeTable();
    table.setId("t1");
    table.setShopId(SHOP);
    table.setName("T1");
    template.insert(table);
  }

  @AfterEach
  void tearDown() {
    dropAll();
    client.close();
  }

  private void dropAll() {
    template.dropCollection(CafeTable.class);
    template.dropCollection(CafeTableGroup.class);
    template.dropCollection(CafeTableOrder.class);
    template.dropCollection(CafeQrSettings.class);
    template.dropCollection(Purchase.class);
  }

  @Test
  void twoCashiersAtOnceGetOneBillWhenTheTableTakesOneCustomer() throws Exception {
    oneCustomerPerTable();
    for (int round = 0; round < 25; round++) {
      template.remove(CafeTableGroup.class).all();
      template.remove(Purchase.class).all();
      template.updateMulti(
          new Query(),
          new Update().unset("claimGroupId").unset("claimedAt"),
          CafeTable.class);

      List<String> got = together(this::open, this::open);

      assertEquals(got.get(0), got.get(1), "round " + round);
      assertEquals(1, purchases.count());
      assertEquals(1, groups.count());
    }
  }

  @Test
  void theCounterAndAPrintKotAtOnceMakeOneBill() throws Exception {
    for (int round = 0; round < 25; round++) {
      String id = "g" + round;
      CafeTableGroup read = groups.save(group(id, null));
      Callable<String> ensure = () -> service.ensureTableBill(SHOP, "u1", read, "T1").getId();

      List<String> got = together(ensure, ensure);

      assertEquals(got.get(0), got.get(1), "round " + round);
      assertEquals(round + 1, purchases.count(), "the loser dropped its own");
    }
  }

  @Test
  void onlyAnOldBillWithNothingOnItIsCancelled() {
    Instant old = Instant.now().minusSeconds(31);
    keep("old", old, 0);
    keep("young", Instant.now().minusSeconds(20), 0);
    keep("used", old, 1);

    open();

    assertEquals(PurchaseStatus.CANCELLED, statusOf("old"));
    assertEquals(CafeTableGroupStatus.CLOSED, groups.findById("g-old").orElseThrow().getStatus());
    assertEquals(PurchaseStatus.CREATED, statusOf("young"));
    assertEquals(CafeTableGroupStatus.OPEN, groups.findById("g-young").orElseThrow().getStatus());
    assertEquals(PurchaseStatus.CREATED, statusOf("used"));
  }

  @Test
  void anItemAddedAfterTheBillWasCancelledIsRefused() {
    keep("old", Instant.now().minusSeconds(31), 0);
    PurchaseTargetedWriter writer = new PurchaseTargetedWriter(template);
    Purchase read = purchases.findById("old").orElseThrow();
    Document before = writer.snapshot(read);

    open();

    read.getItems().add(item());
    assertThrows(ValidationException.class, () -> writer.writeCart(SHOP, read, before));
    assertEquals(0, purchases.findById("old").orElseThrow().getItems().size());
  }

  @Test
  void anItemAddedWhileTheBillIsBeingCancelledIsKept() {
    keep("b", Instant.now().minusSeconds(5), 0);
    CafeTableSessionEnd sessionEnd = mock(CafeTableSessionEnd.class);
    QuotationService quotations =
        new QuotationService(purchases, template, null, null, null, null, null);
    ReflectionTestUtils.setField(quotations, "cafeSessionEnd", sessionEnd);
    // The check runs between the read and the write: another cashier's add lands there.
    doAnswer(
            i -> {
              PurchaseTargetedWriter writer = new PurchaseTargetedWriter(template);
              Purchase read = purchases.findById("b").orElseThrow();
              Document before = writer.snapshot(read);
              read.getItems().add(item());
              read.setUpdatedAt(Instant.now());
              writer.writeCart(SHOP, read, before);
              return null;
            })
        .doNothing()
        .when(sessionEnd)
        .assertCanCancel(any());

    assertThrows(ValidationException.class, () -> quotations.cancelQuotation("b", "u1", SHOP));

    Purchase kept = purchases.findById("b").orElseThrow();
    assertEquals(PurchaseStatus.CREATED, kept.getStatus());
    assertEquals(1, kept.getItems().size());

    quotations.cancelQuotation("b", "u1", SHOP);
    Purchase cancelled = purchases.findById("b").orElseThrow();
    assertEquals(PurchaseStatus.CANCELLED, cancelled.getStatus());
    assertEquals(1, cancelled.getItems().size());
  }

  @Test
  void anItemIsAddedToAnOpenTableBill() {
    keep("b", Instant.now(), 0);
    PurchaseTargetedWriter writer = new PurchaseTargetedWriter(template);
    Purchase read = purchases.findById("b").orElseThrow();
    Document before = writer.snapshot(read);
    read.getItems().add(item());

    writer.writeCart(SHOP, read, before);

    assertEquals(1, purchases.findById("b").orElseThrow().getItems().size());
  }

  /** A paid phone order keeps its table, served or not, until Free table (owner, 1 Jan 2027). */
  @Test
  void aServedPaidPhoneOrderStillHoldsTheTable() {
    keep("old", Instant.now().minusSeconds(31), 0);
    CafeTableOrder paid = new CafeTableOrder();
    paid.setId("o1");
    paid.setShopId(SHOP);
    paid.setGroupId("g-old");
    paid.setStatus(CafeTableOrderStatus.SENT);
    paid.setPaidInFull(true);
    paid.setPurchaseId("own");
    paid.setCreatedAt(Instant.now());
    paid.setDeliveredAt(Instant.now());
    paid = orders.save(paid);

    assertEquals(
        List.of("g-old"),
        occupancy.holding(SHOP, "t1").stream().map(s -> s.group().getId()).toList(),
        "served and paid: the guest is still at the table");

    paid.setDeliveredAt(null);
    orders.save(paid);

    assertEquals(
        List.of("g-old"),
        occupancy.holding(SHOP, "t1").stream().map(s -> s.group().getId()).toList());
  }

  @Test
  void aTableCancelledJustAfterOpeningCanBeOpenedAgainAtOnce() {
    oneCustomerPerTable();
    CafeTableSessionEnd sessionEnd =
        new CafeTableSessionEnd(
            orders, template, claim, new CafeTablePrepaid(orders), mock(CafeStockHoldService.class),
            mock(ShopVouchers.class));
    Purchase bill = purchases.findById(open()).orElseThrow();
    bill.setStatus(PurchaseStatus.CANCELLED);
    purchases.save(bill);

    sessionEnd.end(bill, CafeTableSessionEnd.CANCELLED, "u1");

    CafeTableGroup ended = groups.findById(bill.getCafeTableGroupId()).orElseThrow();
    assertEquals(CafeTableGroupStatus.CLOSED, ended.getStatus());
    assertEquals("CANCELLED", ended.getClosedReason());
    assertNotEquals(bill.getId(), open());
  }

  /**
   * A session the earlier version (#454) kept open after paying (cafe-dine-in-ux I3), stored as that
   * version wrote it: the group let go of its paid bill ({@code purchaseId} null, {@code settledAt}),
   * one counter record per Print KOT press ({@code counter: true}, stamped {@code settledBillId}),
   * one of them delivered. The party keeps the table as paid and not served, takes no more orders,
   * and after Served still holds it until Free table (owner, 1 Jan 2027); the captain still saves.
   */
  @Test
  void aSessionTheEarlierVersionKeptOpenAfterPayingIsHeldUntilFreeTable() {
    oneCustomerPerTable();
    Purchase bill = purchases.findById(open()).orElseThrow();
    String groupId = bill.getCafeTableGroupId();
    paidWithRounds(bill.getId(), "p1", "p2");
    template.updateFirst(
        Query.query(Criteria.where("_id").is(groupId)),
        new Update().unset("purchaseId").set("settledAt", new Date()),
        CafeTableGroup.class);
    counterRecord(groupId, bill.getId(), "p1", true);
    counterRecord(groupId, bill.getId(), "p2", false);

    assertEquals(List.of(groupId), held(), "p2 is still in the kitchen");
    CafeTableOccupancy.Session session = occupancy.holding(SHOP, "t1").get(0);
    assertEquals(bill.getId(), session.bill().getId(), "its paid bill is found by the session id");
    assertEquals(true, CafeTableOccupancy.isPaidNotServed(session, Instant.now()));
    assertEquals(true, CafeTableOccupancy.hasEnded(session.group(), null), "over for ordering");
    assertEquals(1, CafeTableServing.roundsInKitchen(session.bill(), session.orders()), "p1 was delivered");
    assertThrows(ValidationException.class, this::open, "paid, food out: no new bill on this table");

    cashier().setCaptain(SHOP, groupId, " Ravi ");
    assertEquals("Ravi", groups.findById(groupId).orElseThrow().getCaptainName());
    new CafeTableServing(groups, orders, template).served(SHOP, "u1", groupId, "served-1");

    assertEquals(List.of(groupId), held(), "served: still at the table until Free table");
    closeAs(groupId, "CASHIER");
    assertEquals(List.of(), held(), "Free table");
  }

  /**
   * The earlier version closed a session as paid (SETTLED) only with all its counter records
   * delivered, and as SERVED after the last one. Paid today, the first now holds its table until
   * Free table like any paid table (owner, 1 Jan 2027); one closed as SERVED was freed and stays
   * free (cafe-dine-in-ux I3).
   */
  @Test
  void tablesTheEarlierVersionFreedStayFree() {
    Purchase bill = purchases.findById(open()).orElseThrow();
    String groupId = bill.getCafeTableGroupId();
    paidWithRounds(bill.getId(), "p1");
    counterRecord(groupId, bill.getId(), "p1", true);
    closeAs(groupId, CafeTableSessionEnd.SETTLED);
    assertEquals(List.of(groupId), held(), "paid today: held until Free table");

    closeAs(groupId, "SERVED");
    template.updateFirst(
        Query.query(Criteria.where("groupId").is(groupId)),
        new Update().unset("deliveredAt"),
        CafeTableOrder.class);
    assertEquals(List.of(), held(), "closed when its food was delivered");
  }

  @Test
  void cancellingTheTableBillLeavesAPhoneOrderPaidOnItsOwnBill() {
    CafeTableSessionEnd sessionEnd =
        new CafeTableSessionEnd(
            orders, template, claim, new CafeTablePrepaid(orders), mock(CafeStockHoldService.class),
            mock(ShopVouchers.class));
    Purchase bill = purchases.findById(open()).orElseThrow();
    String groupId = bill.getCafeTableGroupId();
    CafeTableOrder phone = counterOrder(groupId, "own");
    phone.setCounter(false);
    phone.setOwnBillId("own");
    phone.setPaidInFull(true);
    orders.save(phone);
    bill.setStatus(PurchaseStatus.CANCELLED);
    purchases.save(bill);

    sessionEnd.end(bill, CafeTableSessionEnd.CANCELLED, "u1");

    assertEquals(List.of(groupId), held());
  }

  // ---- helpers

  private static CafeTableOrder counterOrder(String groupId, String purchaseId) {
    CafeTableOrder o = new CafeTableOrder();
    o.setShopId(SHOP);
    o.setTableId("t1");
    o.setGroupId(groupId);
    o.setStatus(CafeTableOrderStatus.SENT);
    o.setPurchaseId(purchaseId);
    o.setCreatedAt(Instant.now());
    return o;
  }

  /** The bill completed now, with one food round per punch id, none marked served. */
  private void paidWithRounds(String billId, String... punchIds) {
    List<Document> rounds = new ArrayList<>();
    for (String id : punchIds) {
      rounds.add(
          new Document("punchId", id)
              .append("idempotencyKey", "key-" + id)
              .append("deltas", List.of(new Document("sellableRef", "tea").append("name", "Tea").append("quantity", 1)))
              .append("kotIds", List.of("kot-" + id))
              .append("status", "COMPLETE")
              .append("createdAt", new Date()));
    }
    template.updateFirst(
        Query.query(Criteria.where("_id").is(billId)),
        new Update().set("status", "COMPLETED").set("soldAt", new Date()).set("cafeKotPunches", rounds),
        Purchase.class);
  }

  /** A counter record as the earlier version's {@code CafeCounterOrders.insert} stored it. */
  private void counterRecord(String groupId, String billId, String punchId, boolean delivered) {
    Date now = new Date();
    Document d =
        new Document("shopId", SHOP)
            .append("tableId", "t1")
            .append("tableName", "T1")
            .append("groupId", groupId)
            .append("orderNo", 7)
            .append("customerName", null)
            .append("idempotencyKey", "counter-" + punchId)
            .append("items", List.of(new Document("sellableRef", "tea").append("name", "Tea").append("baseQuantity", 1)))
            .append("orderType", "DINE_IN")
            .append("status", "SENT")
            .append("counter", true)
            .append("tokenNo", "12")
            .append("cancelPunchIds", List.of())
            .append("purchaseId", billId)
            .append("punchId", punchId)
            .append("settledBillId", billId)
            .append("paidInFull", false)
            .append("payments", List.of())
            .append("kotPrintedAt", now)
            .append("createdAt", now)
            .append("updatedAt", now);
    if (delivered) {
      d.append("deliveredAt", now);
    }
    template.getCollection("cafe_table_orders").insertOne(d);
  }

  private void closeAs(String groupId, String reason) {
    template.updateFirst(
        Query.query(Criteria.where("_id").is(groupId)),
        new Update().set("status", "CLOSED").set("closedReason", reason),
        CafeTableGroup.class);
  }

  private List<String> held() {
    return occupancy.holding(SHOP, "t1").stream().map(s -> s.group().getId()).toList();
  }

  private CafeQrCashierService cashier() {
    CafeTablePrepaid prepaid = new CafeTablePrepaid(orders);
    CafeTableSessionEnd sessionEnd =
        new CafeTableSessionEnd(
            orders, template, claim, prepaid, mock(CafeStockHoldService.class), mock(ShopVouchers.class));
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    return new CafeQrCashierService(
        orders, groups, factory.getRepository(CafeTableRepository.class),
        factory.getRepository(CafeQrSettingsRepository.class), purchases, mock(PurchaseTargetedWriter.class),
        template, mock(CafeStockHoldService.class), mock(CafeQrOrderService.class), mock(CheckoutService.class),
        service, mock(CustomerDirectory.class), mock(CafeKotService.class), prepaid, claim, sessionEnd);
  }

  private String open() {
    CreateQuotationRequest request = new CreateQuotationRequest();
    request.setCafeTableId("t1");
    return service.open(SHOP, "u1", request).getPurchaseId();
  }

  private void oneCustomerPerTable() {
    CafeQrSettings settings = new CafeQrSettings();
    settings.setId(SHOP);
    settings.setMultipleCustomersPerTable(false);
    template.insert(settings);
  }

  private void keep(String id, Instant updatedAt, int items) {
    groups.save(group("g-" + id, id));
    Purchase bill = bill(id, "g-" + id, updatedAt);
    for (int i = 0; i < items; i++) {
      bill.getItems().add(item());
    }
    purchases.save(bill);
  }

  private PurchaseStatus statusOf(String id) {
    return purchases.findById(id).orElseThrow().getStatus();
  }

  private static PurchaseItem item() {
    PurchaseItem i = new PurchaseItem();
    i.setLineRef("a1");
    return i;
  }

  private static CafeTableGroup group(String id, String purchaseId) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setPurchaseId(purchaseId);
    return g;
  }

  private static Purchase bill(String id, String groupId, Instant updatedAt) {
    Purchase p = new Purchase();
    p.setId(id);
    p.setShopId(SHOP);
    p.setStatus(PurchaseStatus.CREATED);
    p.setCafeTableGroupId(groupId);
    p.setUpdatedAt(updatedAt);
    p.setItems(new ArrayList<>());
    return p;
  }

  private static List<String> together(Callable<String> a, Callable<String> b) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CyclicBarrier start = new CyclicBarrier(2);
      Future<String> first = pool.submit(() -> after(start, a));
      Future<String> second = pool.submit(() -> after(start, b));
      return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
  }

  private static String after(CyclicBarrier start, Callable<String> work) throws Exception {
    start.await(10, TimeUnit.SECONDS);
    return work.call();
  }
}
