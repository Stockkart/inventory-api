package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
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
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse.Session;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse.Table;
import com.inventory.product.service.CheckoutService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The Dine In grid, over the real occupancy rule and the real bill arithmetic. */
class CafeTableBoardTest {

  private static final String SHOP = "shop-1";

  private final Instant now = Instant.now();
  private final List<CafeTable> savedTables = new ArrayList<>();
  private final List<CafeTableGroup> savedGroups = new ArrayList<>();
  private final List<CafeTableOrder> savedOrders = new ArrayList<>();
  private final List<Purchase> savedBills = new ArrayList<>();

  private CafeTableRepository tables;
  private CafeQrSettingsRepository settings;
  private CafeTableGroupRepository groups;
  private CafeTableOrderRepository orders;
  private PurchaseRepository purchases;
  private ShopRepository shops;
  private CafeTableBoard board;

  @BeforeEach
  void setUp() {
    tables = mock(CafeTableRepository.class);
    settings = mock(CafeQrSettingsRepository.class);
    groups = mock(CafeTableGroupRepository.class);
    orders = mock(CafeTableOrderRepository.class);
    purchases = mock(PurchaseRepository.class);
    shops = mock(ShopRepository.class);
    when(tables.findByShopIdOrderBySortOrderAscNameKeyAsc(SHOP)).thenReturn(savedTables);
    when(settings.findById(SHOP)).thenReturn(Optional.empty());
    when(groups.findAllById(any())).thenReturn(savedGroups);
    when(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(SHOP, CafeTableOrderStatus.OPEN))
        .thenAnswer(i -> savedOrders.stream().filter(o -> CafeTableOrderStatus.OPEN.contains(o.getStatus())).toList());
    when(orders.findByShopIdAndStatusAndCreatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.SENT), any()))
        .thenAnswer(i -> savedOrders.stream().filter(o -> o.getStatus() == CafeTableOrderStatus.SENT).toList());
    when(orders.findByGroupIdIn(any()))
        .thenAnswer(
            i -> savedOrders.stream().filter(o -> i.<Collection<String>>getArgument(0).contains(o.getGroupId())).toList());
    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(eq(SHOP), any()))
        .thenAnswer(i -> savedBills.stream().filter(b -> b.getStatus() == i.getArgument(1)).toList());

    CheckoutService checkout = new CheckoutService();
    ReflectionTestUtils.setField(checkout, "shopRepository", shops);
    ReflectionTestUtils.setField(checkout, "purchaseMapper", mock(PurchaseMapper.class));
    CafeQrOrderService orderService = mock(CafeQrOrderService.class, CALLS_REAL_METHODS);
    ReflectionTestUtils.setField(orderService, "checkout", checkout);
    board =
        new CafeTableBoard(
            tables, settings, orders, new CafeTableOccupancy(groups, orders, purchases), orderService);
  }

  @Test
  void listsFreeAndHeldTablesInOrder() {
    table("t2", "Window", true);
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    bill("g1", "500");

    CafeTableBoardResponse r = board.board(SHOP);

    assertTrue(r.multipleCustomers(), "missing setting means on");
    assertEquals(List.of("Window", "T1"), r.tables().stream().map(Table::name).toList());
    assertEquals(List.of(), r.tables().get(0).sessions());
    Session s = r.tables().get(1).sessions().get(0);
    assertEquals("g1", s.groupId());
    assertEquals("bill-g1", s.purchaseId());
    assertEquals("CREATED", s.billStatus());
    assertEquals("Rahul", s.customerName());
    assertEquals(savedGroups.get(0).getCreatedAt(), s.openedAt());
    assertMoney("500", s.amountDue());
    assertMoney("0", s.amountPaid());
    assertFalse(s.paidOnly());
  }

  @Test
  void theSettingIsReported() {
    CafeQrSettings off = new CafeQrSettings();
    off.setMultipleCustomersPerTable(false);
    when(settings.findById(SHOP)).thenReturn(Optional.of(off));
    assertFalse(board.board(SHOP).multipleCustomers());
  }

  @Test
  void theNameIsTheSessionsElseTheBillsElseNone() {
    table("t1", "T1", true);
    group("g1", "t1", null, 60);
    Purchase bill = bill("g1", "500");
    assertNull(onlySession().customerName());
    bill.setCustomerName("Priya");
    assertEquals("Priya", onlySession().customerName());
    savedGroups.get(0).setCustomerName("Rahul");
    assertEquals("Rahul", onlySession().customerName());
  }

  @Test
  void aRegisteredCustomerPickedForTheBillIsTheNameShown() {
    table("t1", "T1", true);
    group("g1", "t1", "Guest name", 60);
    Purchase bill = bill("g1", "500");
    bill.setCustomerName("Indal ji");
    bill.setCustomerId("c1");

    assertEquals("Indal ji", onlySession().customerName());
  }

  @Test
  void theBoardCarriesEachTablesColour() {
    table("t1", "T1", true).setColor("rose");
    table("t2", "T2", true);

    assertEquals("rose", board.board(SHOP).tables().get(0).color());
    assertNull(board.board(SHOP).tables().get(1).color());
  }

  @Test
  void aNameTypedOnAGeneralCustomerBillIsTheNameShown() {
    table("t1", "T1", true);
    group("g1", "t1", "Guest name", 60);
    Purchase bill = bill("g1", "500");
    bill.setCustomerName("Indal ji");
    bill.setCustomerId("general");

    assertEquals("Indal ji", onlySession().customerName());
  }

  @Test
  void amountDueLeavesOutPaidMoney() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    bill("g1", "500");
    paid(order("sent", "g1", CafeTableOrderStatus.SENT, "200"), "150").setPurchaseId("bill-g1");
    paid(order("waiting", "g1", CafeTableOrderStatus.READY, "120"), "20");
    // Paid in full with a bill of its own: neither its food nor its money is on the shared bill.
    CafeTableOrder own = paid(order("own", "g1", CafeTableOrderStatus.SENT, "80"), "80");
    own.setPaidInFull(true);
    own.setPurchaseId("own-bill");
    paid(order("rejected", "g1", CafeTableOrderStatus.REJECTED, "70"), "70");

    Session s = onlySession();

    assertMoney("450", s.amountDue()); // 500 - 150, and 120 - 20
    assertMoney("250", s.amountPaid());
    assertEquals(1, s.waitingCount());
    assertEquals(0, s.stalledCount());
    assertFalse(s.paidOnly());
  }

  @Test
  void moneyPaidAheadOnOnePartNeverLowersAnother() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    bill("g1", "100");
    paid(order("sent", "g1", CafeTableOrderStatus.SENT, "100"), "130").setPurchaseId("bill-g1");
    paid(order("ahead", "g1", CafeTableOrderStatus.READY, "50"), "60");
    order("unpaid", "g1", CafeTableOrderStatus.READY, "40");

    assertMoney("40", onlySession().amountDue());
  }

  @Test
  void aFullyPaidSessionIsDueZeroAndPaidOnly() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    paidUndelivered("own", "g1");

    Session s = onlySession();

    assertMoney("0", s.amountDue());
    assertMoney("80", s.amountPaid());
    assertTrue(s.paidOnly());
    assertNull(s.purchaseId());
    assertNull(s.billStatus());

    order("next", "g1", CafeTableOrderStatus.READY, "40");
    assertFalse(onlySession().paidOnly(), "something waits for the cashier");
  }

  @Test
  void moneyPaidBeyondTheBillIsToGoBack() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "0");
    paid(order("sent", "g1", CafeTableOrderStatus.SENT, "150"), "150").setPurchaseId(bill.getId());

    Session s = onlySession();

    assertMoney("0", s.amountDue());
    assertMoney("150", s.amountToReturn());
  }

  @Test
  void nothingGoesBackWhileTheBillCoversWhatWasPaid() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    bill("g1", "500");
    paid(order("sent", "g1", CafeTableOrderStatus.SENT, "200"), "150").setPurchaseId("bill-g1");

    assertMoney("0", onlySession().amountToReturn());
  }

  @Test
  void aStalledOrderIsCountedAndNotPaidOnly() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    paidUndelivered("stuck", "g1").setPurchaseId(null);

    Session s = onlySession();

    assertEquals(1, s.stalledCount());
    assertEquals(0, s.waitingCount());
    assertFalse(s.paidOnly());
  }

  @Test
  void inactiveTableShowsOnlyWhileHeld() {
    table("t1", "T1", false);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "500");
    Table held = board.board(SHOP).tables().get(0);
    assertFalse(held.active());
    assertEquals(1, held.sessions().size());

    bill.setItems(new ArrayList<>());
    assertEquals(List.of(), board.board(SHOP).tables());
  }

  @Test
  void undoDeliveredAfterAnotherCustomerTookTheTableShowsBothAndTheNewOneKeepsTheClaim() {
    CafeTable t1 = table("t1", "T1", true);
    group("g1", "t1", "Rahul", 3600);
    CafeTableOrder first = paidUndelivered("own", "g1");
    first.setDeliveredAt(now);
    group("g2", "t1", "Priya", 60);
    bill("g2", "300");
    t1.setClaimGroupId("g2");
    assertEquals(List.of("g2"), board.board(SHOP).tables().get(0).sessions().stream().map(Session::groupId).toList());

    first.setDeliveredAt(null);

    assertEquals(
        List.of("g1", "g2"),
        board.board(SHOP).tables().get(0).sessions().stream().map(Session::groupId).toList());
    assertEquals("g2", t1.getClaimGroupId());
  }

  @Test
  void readsDoNotGrowWithTablesOrOrders() {
    for (int i = 0; i < 20; i++) {
      table("t" + i, "T" + i, true);
      group("g" + i, "t" + i, "Guest " + i, 60);
      bill("g" + i, "100");
    }
    for (int i = 0; i < 50; i++) {
      order("o" + i, "g" + i % 20, CafeTableOrderStatus.READY, "10");
    }

    assertEquals(50, board.board(SHOP).tables().stream().mapToInt(t -> t.sessions().get(0).waitingCount()).sum());

    verify(tables).findByShopIdOrderBySortOrderAscNameKeyAsc(SHOP);
    verify(settings).findById(SHOP);
    verify(groups).findAllById(any());
    verify(purchases).findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, PurchaseStatus.CREATED);
    verify(purchases).findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, PurchaseStatus.PENDING);
    verify(orders).findByShopIdAndStatusInOrderByCreatedAtAsc(SHOP, CafeTableOrderStatus.OPEN);
    verify(orders).findByShopIdAndStatusAndCreatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.SENT), any());
    verify(orders).findByGroupIdIn(any());
    verifyNoMoreInteractions(tables, settings, groups, purchases, orders);
    verifyNoInteractions(shops);
  }

  @Test
  void needsAShop() {
    assertThrows(AuthenticationException.class, () -> board.board(null));
    verifyNoInteractions(tables, settings, groups, purchases, orders);
  }

  // ---- helpers

  private Session onlySession() {
    List<Session> sessions = board.board(SHOP).tables().get(0).sessions();
    assertEquals(1, sessions.size());
    return sessions.get(0);
  }

  private CafeTable table(String id, String name, boolean active) {
    CafeTable t = new CafeTable();
    t.setId(id);
    t.setShopId(SHOP);
    t.setName(name);
    t.setActive(active);
    savedTables.add(t);
    return t;
  }

  private void group(String id, String tableId, String customer, int secondsAgo) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(SHOP);
    g.setTableId(tableId);
    g.setCustomerName(customer);
    g.setCreatedAt(now.minusSeconds(secondsAgo));
    savedGroups.add(g);
  }

  private Purchase bill(String groupId, String total) {
    Purchase p = new Purchase();
    p.setId("bill-" + groupId);
    p.setShopId(SHOP);
    p.setCafeTableGroupId(groupId);
    p.setStatus(PurchaseStatus.CREATED);
    p.setItems(new ArrayList<>(List.of(new PurchaseItem())));
    p.setGrandTotal(new BigDecimal(total));
    savedBills.add(p);
    return p;
  }

  private CafeTableOrder paidUndelivered(String id, String groupId) {
    CafeTableOrder o = paid(order(id, groupId, CafeTableOrderStatus.SENT, "80"), "80");
    o.setPaidInFull(true);
    o.setPurchaseId("own-bill");
    return o;
  }

  private CafeTableOrder order(String id, String groupId, CafeTableOrderStatus status, String price) {
    PurchaseItem line = new PurchaseItem();
    line.setSellMode("menu");
    line.setPriceToRetail(new BigDecimal(price));
    line.setMaximumRetailPrice(new BigDecimal(price));
    line.setQuantity(BigDecimal.ONE);
    line.setBaseQuantity(1);
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setGroupId(groupId);
    o.setStatus(status);
    o.setItems(new ArrayList<>(List.of(line)));
    o.setCreatedAt(now);
    savedOrders.add(o);
    return o;
  }

  private static CafeTableOrder paid(CafeTableOrder o, String amount) {
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setMode("UPI");
    p.setAmount(new BigDecimal(amount));
    o.getPayments().add(p);
    return o;
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }
}
