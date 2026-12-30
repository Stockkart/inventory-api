package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.plan.api.Entitlements;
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
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import com.inventory.user.api.CustomerDirectory;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * Two first KOTs of one session at once, against a real MongoDB (localhost:27017, throwaway
 * database; skipped when none answers): only one bill may come of it, with both orders' lines.
 */
class CafeQrCashierServiceMongoTest {

  private static final String SHOP = "shop-1";

  private MongoClient client;
  private String dbName;
  private MongoTemplate template;
  private CafeTableOrderRepository orders;
  private CafeTableGroupRepository groups;
  private PurchaseRepository purchases;
  private CafeQrCashierService service;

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
    dbName = "sk_kot_test_" + UUID.randomUUID().toString().replace("-", "");
    template = new MongoTemplate(client, dbName);
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    orders = factory.getRepository(CafeTableOrderRepository.class);
    groups = factory.getRepository(CafeTableGroupRepository.class);
    purchases = factory.getRepository(PurchaseRepository.class);

    CheckoutService checkout = mock(CheckoutService.class);
    doAnswer(i -> {
      Purchase cart = i.getArgument(0);
      cart.setItems(i.getArgument(1));
      return null;
    }).when(checkout).applyCartTotals(any(), any(), any());
    PurchaseMapper mapper = mock(PurchaseMapper.class);
    when(mapper.toPurchaseForCart(any(), any(), any(), any(), any(), any(), anyString(), anyString(), any(), any()))
        .thenAnswer(i -> {
          Purchase p = new Purchase();
          p.setShopId(SHOP);
          p.setStatus(PurchaseStatus.CREATED);
          return p;
        });
    QuotationCreateOrchestrator tokens = mock(QuotationCreateOrchestrator.class);
    when(tokens.allocateTokenForNewQuotation(anyString(), anyString())).thenReturn(Optional.empty());
    CafeQrOrderService orderService = mock(CafeQrOrderService.class);
    when(orderService.amountOf(any())).thenReturn(BigDecimal.ZERO);
    CafeKotService kot = mock(CafeKotService.class);
    when(kot.punch(anyString(), anyString(), anyString(), anyString(), any())).thenReturn(List.of());
    service =
        new CafeQrCashierService(
            orders, groups, mock(CafeTableRepository.class), mock(CafeQrSettingsRepository.class), purchases,
            new PurchaseTargetedWriter(template), template, mock(CafeStockHoldService.class),
            orderService, checkout,
            new CafeTableBills(
                mock(CafeTableRepository.class), groups, mock(CafeQrSettingsRepository.class), purchases, mapper,
                template, mock(CafeTableOccupancy.class), mock(CafeTableClaim.class), checkout,
                mock(QuotationService.class), tokens, mock(CustomerDirectory.class), mock(Entitlements.class),
                new CafeTablePrepaid(orders)),
            mock(CustomerDirectory.class), kot,
            new CafeTablePrepaid(orders), mock(CafeTableClaim.class), mock(CafeTableSessionEnd.class));
  }

  @AfterEach
  void drop() {
    if (client != null) {
      client.getDatabase(dbName).drop();
      client.close();
    }
  }

  private void readyOrder(String id) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setTableId("t1");
    o.setTableName("T1");
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.READY);
    PurchaseItem item = new PurchaseItem();
    item.setName("Cake");
    item.setBaseQuantity(1);
    item.setPriceToRetail(new BigDecimal("100"));
    o.setItems(new ArrayList<>(List.of(item)));
    orders.insert(o);
  }

  @Test
  void twoFirstKotsAtOnceMakeOneBillWithBothOrdersLines() throws Exception {
    CafeTableGroup g = new CafeTableGroup();
    g.setId("g1");
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setStatus(CafeTableGroupStatus.OPEN);
    groups.insert(g);
    readyOrder("o1");
    readyOrder("o2");

    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<?>> done = new ArrayList<>();
    for (String id : List.of("o1", "o2")) {
      done.add(
          pool.submit(
              () -> {
                go.await();
                // A press that loses a write race fails cleanly and is pressed again, as the cashier would.
                for (int attempt = 0; attempt < 5; attempt++) {
                  try {
                    service.kot(SHOP, "u1", id);
                    return null;
                  } catch (RuntimeException e) {
                    Thread.sleep(30);
                  }
                }
                throw new IllegalStateException("kot never finished for " + id);
              }));
    }
    go.countDown();
    for (Future<?> f : done) {
      f.get();
    }
    pool.shutdownNow();

    List<Purchase> bills = purchases.findAll();
    assertEquals(1, bills.size(), "the losing press dropped its own bill");
    String billId = groups.findById("g1").orElseThrow().getPurchaseId();
    assertEquals(bills.get(0).getId(), billId);
    List<String> refs = bills.get(0).getItems().stream().map(PurchaseItem::getLineRef).toList();
    assertEquals(2, refs.size(), refs.toString());
    assertNotNull(orders.findById("o1").orElseThrow().getPurchaseId());
    assertEquals(billId, orders.findById("o2").orElseThrow().getPurchaseId());
  }

  @Test
  void aTakeAwayOrdersBillLinesSaySoAndAMergeKeepsIt() {
    session("g1");
    session("g2");
    readyOrder("o1");
    CafeTableOrder parcel = orders.findById("o1").orElseThrow();
    parcel.setOrderType(CafeOrderType.TAKE_AWAY);
    orders.save(parcel);
    readyOrder("o2");
    CafeTableOrder other = orders.findById("o2").orElseThrow();
    other.setGroupId("g2");
    orders.save(other);
    service.kot(SHOP, "u1", "o1");
    service.kot(SHOP, "u1", "o2");
    assertEquals(List.of(CafeOrderType.TAKE_AWAY), typesOnBillOf("g1"));

    service.mergeGroups(SHOP, "g1", "g2");

    assertEquals(List.of(CafeOrderType.DINE_IN, CafeOrderType.TAKE_AWAY), typesOnBillOf("g2"));
  }

  @Test
  void aBillWrittenSinceItWasReadIsNotCancelled() {
    Purchase bill = new Purchase();
    bill.setShopId(SHOP);
    bill.setStatus(PurchaseStatus.CREATED);
    bill.setUpdatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    purchases.insert(bill);
    Purchase read = purchases.findById(bill.getId()).orElseThrow();
    PurchaseTargetedWriter writer = new PurchaseTargetedWriter(template);
    bill.setUpdatedAt(Instant.parse("2026-01-01T00:00:01Z"));
    purchases.save(bill);

    assertFalse(writer.cancelIfUnchanged(SHOP, read));
    assertTrue(writer.cancelIfUnchanged(SHOP, purchases.findById(bill.getId()).orElseThrow()));
    assertEquals(PurchaseStatus.CANCELLED, purchases.findById(bill.getId()).orElseThrow().getStatus());
  }

  private void session(String id) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setStatus(CafeTableGroupStatus.OPEN);
    groups.insert(g);
  }

  private List<CafeOrderType> typesOnBillOf(String groupId) {
    String billId = groups.findById(groupId).orElseThrow().getPurchaseId();
    return purchases.findById(billId).orElseThrow().getItems().stream()
        .map(PurchaseItem::getOrderType)
        .toList();
  }
}
