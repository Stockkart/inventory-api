package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.plan.api.Entitlements;
import com.inventory.pluginengine.cart.CartLineContributor;
import com.inventory.pluginengine.cart.CartLineInput;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.cart.CartSellMode;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import com.inventory.product.validation.CheckoutValidator;
import com.inventory.user.api.CustomerDirectory;
import com.inventory.user.service.CustomerService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Several people writing one table's bill at once, against a real MongoDB. Runs only with {@code
 * -Dstockkart.test.mongo.uri=…}; it makes its own database and drops only that.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeTableBillWritersIT {

  private static final String SHOP = "shop-1";
  private static final Map<String, BigDecimal> PRICES =
      Map.of("menu:tea", new BigDecimal("40"), "menu:coke", new BigDecimal("50"));

  private MongoClient client;
  private MongoTemplate template;
  private PurchaseRepository purchases;
  private CafeTableGroupRepository groups;
  private CafeTableOrderRepository orders;
  private HookedWriter writer;
  private CheckoutService checkout;
  private CafeQrCashierService cashier;

  /** Every writer takes a snapshot right after it reads the bill; the hook runs there. */
  private static final class HookedWriter extends PurchaseTargetedWriter {
    private volatile Runnable afterRead = () -> {};

    HookedWriter(MongoTemplate template) {
      super(template);
    }

    @Override
    public Document snapshot(Purchase purchase) {
      Document read = super.snapshot(purchase);
      afterRead.run();
      return read;
    }

    void onceAfterRead(Runnable otherWriter) {
      afterRead =
          () -> {
            afterRead = () -> {};
            otherWriter.run();
          };
    }
  }

  @BeforeEach
  void connect() {
    client = MongoClients.create(System.getProperty("stockkart.test.mongo.uri"));
    template =
        new MongoTemplate(client, "table_bill_it_" + UUID.randomUUID().toString().replace("-", ""));
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    purchases = factory.getRepository(PurchaseRepository.class);
    groups = factory.getRepository(CafeTableGroupRepository.class);
    orders = factory.getRepository(CafeTableOrderRepository.class);
    writer = new HookedWriter(template);
    PurchaseMapper mapper = mock(PurchaseMapper.class);

    CartLineContributor menu = mock(CartLineContributor.class);
    when(menu.buildLines(any(), any()))
        .thenAnswer(
            i ->
                i.<List<CartLineInput>>getArgument(0).stream()
                    .map(CafeTableBillWritersIT::snapshotOf)
                    .toList());
    CartContributorResolver contributors = mock(CartContributorResolver.class);
    when(contributors.resolveContributor(SHOP)).thenReturn(Optional.of(menu));
    ShopRepository shops = mock(ShopRepository.class);
    when(shops.findById(anyString())).thenReturn(Optional.empty());
    checkout = new CheckoutService();
    ReflectionTestUtils.setField(checkout, "purchaseTargetedWriter", writer);
    ReflectionTestUtils.setField(checkout, "purchaseMapper", mapper);
    ReflectionTestUtils.setField(checkout, "shopRepository", shops);
    ReflectionTestUtils.setField(checkout, "checkoutValidator", new CheckoutValidator());
    ReflectionTestUtils.setField(checkout, "cartContributorResolver", contributors);
    ReflectionTestUtils.setField(checkout, "cartLineSnapshotMapper", new CartLineSnapshotMapper(mapper));
    ReflectionTestUtils.setField(
        checkout,
        "quotationService",
        new QuotationService(
            purchases, template, mapper, mock(CustomerService.class),
            mock(QuotationCreateOrchestrator.class), mock(MetricsWrapper.class),
            mock(CafeStockHoldService.class)));

    CafeQrOrderService orderService = mock(CafeQrOrderService.class);
    when(orderService.amountOf(any())).thenReturn(BigDecimal.ZERO);
    CafeQrSettingsRepository settings = factory.getRepository(CafeQrSettingsRepository.class);
    CafeTableRepository tables = factory.getRepository(CafeTableRepository.class);
    CafeTablePrepaid prepaid = new CafeTablePrepaid(orders);
    cashier =
        new CafeQrCashierService(
            orders, groups, tables, settings, purchases, writer, template,
            mock(CafeStockHoldService.class), orderService, checkout,
            new CafeTableBills(
                tables, groups, settings, purchases, mapper, template, mock(CafeTableOccupancy.class),
                mock(CafeTableClaim.class), checkout, mock(QuotationService.class),
                mock(QuotationCreateOrchestrator.class), mock(CustomerDirectory.class),
                mock(Entitlements.class), prepaid),
            mock(CustomerDirectory.class), mock(CafeKotService.class), prepaid,
            mock(CafeTableClaim.class), mock(CafeTableSessionEnd.class));
  }

  @AfterEach
  void drop() {
    template.getDb().drop();
    client.close();
  }

  // ---- two cashiers

  @Test
  void twoDishesAddedAtOnceAreBothOnTheBillAndInItsTotal() throws Exception {
    for (int round = 0; round < 25; round++) {
      String bill = tableBill("b" + round);

      together(() -> add(bill, "menu:tea", 1), () -> add(bill, "menu:coke", 1));

      assertEquals(Map.of("menu:tea", 1, "menu:coke", 1), quantities(bill), "round " + round);
      assertTotalIs("90", bill);
    }
  }

  @Test
  void oneDishAddedTwiceAtOnceIsOneLineOfTwo() throws Exception {
    for (int round = 0; round < 25; round++) {
      String bill = tableBill("b" + round);

      together(() -> add(bill, "menu:tea", 1), () -> add(bill, "menu:tea", 1));

      assertEquals(1, read(bill).getItems().size(), "round " + round);
      assertEquals(Map.of("menu:tea", 2), quantities(bill));
      assertTotalIs("80", bill);
      add(bill, "menu:coke", 1);
      assertTotalIs("130", bill);
    }
  }

  @Test
  void anAddRacingAPunchKeepsWhatTheKitchenWasSent() throws Exception {
    CafeCartPuncher puncher = new CafeCartPuncher(template);
    for (int round = 0; round < 25; round++) {
      String bill = tableBill("b" + round);
      add(bill, "menu:tea", 2);
      String key = "k" + round;

      together(
          () -> add(bill, "menu:tea", 1),
          () -> {
            writer.snapshot(null);
            puncher.claimAndReconcile(SHOP, bill, key, key, "u1", CafeOrderType.DINE_IN);
          });

      Purchase after = read(bill);
      PurchaseItem tea = after.getItems().get(0);
      assertEquals(3, tea.getBaseQuantity());
      assertEquals(1, after.getCafeKotPunches().size());
      assertEquals(
          after.getCafeKotPunches().get(0).getDeltas().get(0).getQuantity(),
          tea.getKotSentQuantity(),
          "the line says what the ticket said, round " + round);
      assertTotalIs("120", bill);
    }
  }

  @Test
  void anAddRacingASettlementIsBilledOrRefused() throws Exception {
    for (int round = 0; round < 25; round++) {
      String bill = tableBill("b" + round);
      add(bill, "menu:tea", 1);
      boolean[] ok = new boolean[2];

      together(
          () -> {
            try {
              add(bill, "menu:coke", 1);
              ok[0] = true;
            } catch (ValidationException refused) {
              // The bill was closed first.
            }
          },
          () -> ok[1] = settle(bill));

      Purchase after = read(bill);
      assertTrue(ok[0] ^ ok[1], "exactly one of them won, round " + round);
      assertEquals(ok[1], after.getStatus() == PurchaseStatus.COMPLETED);
      assertEquals(ok[0] ? 2 : 1, after.getItems().size());
      assertTotalIs(ok[0] ? "90" : "40", bill);
    }
  }

  @Test
  void aBillThatNeverStopsChangingAsksToReload() {
    String bill = tableBill("b");
    AtomicInteger changes = new AtomicInteger();
    writer.afterRead =
        () ->
            template.updateFirst(
                Query.query(Criteria.where("_id").is(bill)),
                new Update().set("updatedAt", Instant.now().plusSeconds(changes.incrementAndGet())),
                Purchase.class);

    BaseException refused =
        assertThrows(BaseException.class, () -> add(bill, "menu:tea", 1));

    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, refused.getErrorCode());
    assertEquals(0, read(bill).getItems().size());
  }

  // ---- the kitchen press, reject and merge

  @Test
  void aGuestsOrderSentWhileACashierAddsIsAllBilled() throws Exception {
    for (int round = 0; round < 25; round++) {
      String bill = tableBill("b" + round);
      order("o" + round, bill, CafeTableOrderStatus.READY);
      String orderId = "o" + round;

      together(() -> cashier.kot(SHOP, "u1", orderId), () -> add(bill, "menu:coke", 1));

      assertEquals(Map.of("menu:tea", 1, "menu:coke", 1), quantities(bill), "round " + round);
      assertTotalIs("90", bill);
      assertNotNull(orders.findById(orderId).orElseThrow().getPurchaseId());
    }
  }

  @Test
  void takingAnOrderOffTheBillKeepsAnItemAddedMeanwhile() {
    String bill = tableBill("b");
    CafeTableOrder stalled = order("o1", bill, CafeTableOrderStatus.SENT);
    stalled.setPunchId("p");
    stalled.setUpdatedAt(Instant.now().minusSeconds(60));
    orders.save(stalled);
    Purchase withLine = read(bill);
    PurchaseItem line = tea();
    line.setLineRef("qr:o1:0");
    Document before = writer.snapshot(withLine);
    checkout.applyCartTotals(withLine, new ArrayList<>(List.of(line)), BillingMode.REGULAR);
    writer.writeCart(SHOP, withLine, before);
    writer.onceAfterRead(() -> add(bill, "menu:coke", 1));

    cashier.reject(SHOP, "u1", "o1", null);

    assertEquals(Map.of("menu:coke", 1), quantities(bill));
    assertTotalIs("50", bill);
  }

  @Test
  void aMergeKeepsAnItemAddedToTheTargetMeanwhile() {
    String source = tableBill("a");
    String target = tableBill("b");
    add(source, "menu:tea", 1);
    writer.onceAfterRead(() -> add(target, "menu:coke", 1));

    cashier.mergeGroups(SHOP, "g-a", "g-b");

    assertEquals(Map.of("menu:tea", 1, "menu:coke", 1), quantities(target));
    assertTotalIs("90", target);
    assertEquals(PurchaseStatus.CANCELLED, read(source).getStatus());
  }

  // ---- helpers

  private void add(String billId, String dish, int quantity) {
    MockHttpServletRequest http = new MockHttpServletRequest();
    http.setAttribute("shopId", SHOP);
    http.setAttribute("userId", "u1");
    AddToCartRequest.CartItem item = new AddToCartRequest.CartItem();
    item.setSellableRef(dish);
    item.setQuantity(quantity);
    AddToCartRequest request = new AddToCartRequest();
    request.setBusinessType("cafe");
    request.setPurchaseId(billId);
    request.setItems(List.of(item));
    checkout.addToCart(request, http);
  }

  /** The settlement's own write: everything it changes, guarded on the total it charged. */
  private boolean settle(String billId) {
    Purchase bill = read(billId);
    Document before = writer.snapshot(bill);
    bill.setStatus(PurchaseStatus.COMPLETED);
    bill.setUpdatedAt(Instant.now());
    return writer.writeChangedFields(SHOP, bill, before) == 1;
  }

  /** Runs both at once; neither goes on until both have read the bill. */
  private void together(Runnable a, Runnable b) throws Exception {
    CountDownLatch bothRead = new CountDownLatch(2);
    writer.afterRead =
        () -> {
          bothRead.countDown();
          try {
            assertTrue(bothRead.await(10, TimeUnit.SECONDS));
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
        };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Object> first = Executors.callable(a);
      Callable<Object> second = Executors.callable(b);
      for (Future<Object> done : pool.invokeAll(List.of(first, second))) {
        done.get(10, TimeUnit.SECONDS);
      }
    } finally {
      pool.shutdownNow();
      writer.afterRead = () -> {};
    }
  }

  private String tableBill(String id) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId("g-" + id);
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setStatus(CafeTableGroupStatus.OPEN);
    g.setPurchaseId(id);
    groups.save(g);
    Purchase p = new Purchase();
    p.setId(id);
    p.setShopId(SHOP);
    p.setUserId("u1");
    p.setStatus(PurchaseStatus.CREATED);
    p.setBillingMode(BillingMode.REGULAR);
    p.setCafeTableGroupId("g-" + id);
    p.setGrandTotal(BigDecimal.ZERO);
    p.setUpdatedAt(Instant.now());
    p.setItems(new ArrayList<>());
    purchases.save(p);
    return id;
  }

  private CafeTableOrder order(String id, String billId, CafeTableOrderStatus status) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setTableId("t1");
    o.setTableName("T1");
    o.setGroupId("g-" + billId);
    o.setStatus(status);
    o.setItems(new ArrayList<>(List.of(tea())));
    return orders.save(o);
  }

  private static CartLineSnapshot snapshotOf(CartLineInput input) {
    BigDecimal price = PRICES.get(input.getSellableRef());
    return CartLineSnapshot.builder()
        .sellableRef(input.getSellableRef())
        .sellMode(CartSellMode.MENU)
        .name(input.getSellableRef())
        .quantity(BigDecimal.valueOf(input.getQuantity()))
        .baseQuantity(input.getQuantity())
        .maximumRetailPrice(price)
        .priceToRetail(price)
        .totalAmount(price.multiply(BigDecimal.valueOf(input.getQuantity())))
        .build();
  }

  private static PurchaseItem tea() {
    return new CartLineSnapshotMapper(mock(PurchaseMapper.class))
        .toPurchaseItem(snapshotOf(CartLineInput.builder().sellableRef("menu:tea").quantity(1).build()));
  }

  private Purchase read(String id) {
    return purchases.findById(id).orElseThrow();
  }

  private Map<String, Integer> quantities(String billId) {
    return read(billId).getItems().stream()
        .collect(Collectors.toMap(PurchaseItem::getSellableRef, PurchaseItem::getBaseQuantity));
  }

  private void assertTotalIs(String expected, String billId) {
    BigDecimal stored = read(billId).getGrandTotal();
    assertEquals(0, new BigDecimal(expected).compareTo(stored), "stored total is " + stored);
  }
}
