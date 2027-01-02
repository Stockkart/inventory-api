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
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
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
    // As the query: open bills, and bills paid since the day began (G1; the round filter is the rule's).
    when(purchases.findCafeTableBillsHolding(eq(SHOP), any()))
        .thenAnswer(
            i ->
                savedBills.stream()
                    .filter(
                        b ->
                            b.getStatus() == PurchaseStatus.CREATED
                                || b.getStatus() == PurchaseStatus.PENDING
                                || (b.getStatus() == PurchaseStatus.COMPLETED
                                    && b.getSoldAt() != null
                                    && !b.getSoldAt().isBefore(i.getArgument(1))))
                    .toList());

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
    // Served, but paid today: Rahul keeps his place until Free table.
    savedGroups.get(0).setStatus(CafeTableGroupStatus.CLOSED);
    savedGroups.get(0).setClosedReason("FREED");
    group("g2", "t1", "Priya", 60);
    bill("g2", "300");
    t1.setClaimGroupId("g2");
    assertEquals(List.of("g2"), board.board(SHOP).tables().get(0).sessions().stream().map(Session::groupId).toList());
    savedGroups.get(0).setStatus(CafeTableGroupStatus.OPEN);
    savedGroups.get(0).setClosedReason(null);

    first.setDeliveredAt(null);

    assertEquals(
        List.of("g1", "g2"),
        board.board(SHOP).tables().get(0).sessions().stream().map(Session::groupId).toList());
    assertEquals("g2", t1.getClaimGroupId());
  }

  @Test
  void aCounterBillCountsItsLinesAndTheOnesTheKitchenHasNot() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "500");
    bill.setItems(new ArrayList<>(List.of(line(2, 2), line(4, 1), line(1, null), line(0, 1))));

    Session s = onlySession();

    assertEquals(7, s.itemCount(), "by quantity, as the order panel counts; a line cancelled to zero adds none");
    assertEquals(3, s.unsentCount(), "more than sent, never sent, and a cancellation to send");
    assertEquals(0, s.cookingCount());

    bill.setItems(new ArrayList<>(List.of(line(2, 2), line(4, 4))));
    assertEquals(6, onlySession().itemCount());
    assertEquals(0, onlySession().unsentCount());
  }

  @Test
  void phoneOrdersAddTheirLinesUntilTheyAreOnTheBillAndCountAsCookingUntilDelivered() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    order("waiting", "g1", CafeTableOrderStatus.READY, "120");
    Session s = onlySession();
    assertEquals(1, s.itemCount());
    assertEquals(0, s.unsentCount(), "a waiting order is told by waitingCount");
    assertEquals(0, s.cookingCount());

    Purchase bill = bill("g1", "200");
    bill.setItems(new ArrayList<>(List.of(line(1, 1), line(1, 1))));
    CafeTableOrder sent = order("sent", "g1", CafeTableOrderStatus.SENT, "200");
    sent.setPurchaseId(bill.getId());
    paidUndelivered("own", "g1");
    s = onlySession();
    assertEquals(4, s.itemCount(), "the bill's two, the waiting order's, the own-bill order's");
    assertEquals(2, s.inKitchenCount(), "the phone orders only: the bill has no counter round");
    assertEquals(3, s.phoneOrderCount(), "the guest ordered from a phone (F2)");
    assertEquals(2, s.cookingCount());

    sent.setDeliveredAt(now);
    assertEquals(1, onlySession().cookingCount());
    sent.setDeliveredAt(null);
    sent.setCreatedAt(now.minusSeconds(25 * 3600));
    assertEquals(1, onlySession().cookingCount(), "as the Cooking tab: the last day only");
  }

  @Test
  void aStalledOrderIsNotCooking() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    paidUndelivered("stuck", "g1").setPurchaseId(null);

    assertEquals(0, onlySession().cookingCount());
  }

  /** Counter rounds are with the kitchen until marked served; a phone round is its order's (F3). */
  @Test
  void inKitchenCountsUnservedCounterRoundsAndCookingPhoneOrders() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "500");
    bill.setItems(new ArrayList<>(List.of(line(2, 2))));
    bill.setCafeKotPunches(
        new ArrayList<>(List.of(punch("k1", 2), punch("k2", -1), punch("qr-x", 1), punch("k3", 1))));
    Session s = onlySession();
    assertEquals(2, s.inKitchenCount(), "k1 and k3: a cancel-only round and a phone round do not count");
    assertEquals(0, s.phoneOrderCount(), "a counter bill");
    assertEquals(0, s.cookingCount());
    assertNull(s.servedAt());

    bill.getCafeKotPunches().get(0).setServedAt(now);
    savedGroups.get(0).setServedAt(now);
    s = onlySession();
    assertEquals(1, s.inKitchenCount());
    assertEquals(now, s.servedAt(), "the last press, for undo");

    CafeTableOrder sent = order("sent", "g1", CafeTableOrderStatus.SENT, "200");
    sent.setPurchaseId(bill.getId());
    assertEquals(2, onlySession().inKitchenCount());
    sent.setDeliveredAt(now);
    bill.getCafeKotPunches().get(3).setServedAt(now);
    assertEquals(0, onlySession().inKitchenCount());
  }

  // ---- a paid table stays taken until its food is served (cafe-dine-in-ux G1, G5)

  @Test
  void aPaidTableWithFoodOutShowsPaidNotServed() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "860");
    bill.setItems(new ArrayList<>(List.of(line(2, 2), line(1, 0))));
    bill.setCafeKotPunches(new ArrayList<>(List.of(punch("k1", 2))));
    bill.setStatus(PurchaseStatus.COMPLETED);
    bill.setPaymentMethod("CASH");
    bill.setSoldAt(now);
    savedGroups.get(0).setStatus(CafeTableGroupStatus.CLOSED);
    savedGroups.get(0).setClosedReason(CafeTableSessionEnd.SETTLED);
    savedGroups.get(0).setPurchaseId(bill.getId());

    Session s = onlySession();
    assertTrue(s.paidNotServed());
    assertEquals("COMPLETED", s.billStatus());
    assertMoney("0", s.amountDue());
    assertMoney("0", s.amountToReturn());
    assertEquals(0, s.unsentCount(), "a paid bill sends nothing more");
    assertEquals(1, s.inKitchenCount());
    assertTrue(s.paidOnly(), "Free table is allowed (G2)");
    assertEquals("CASH", s.lastPaymentMode());
    assertEquals(now, s.lastPaymentAt());
    assertMoney("860", s.lastPaymentAmount());

    bill.getCafeKotPunches().get(0).setServedAt(now);
    Session served = onlySession();
    assertFalse(served.paidNotServed(), "served");
    assertTrue(served.paidOnly(), "still at the table, with Free table (owner, 1 Jan 2027)");
  }

  @Test
  void anOpenSessionIsNotPaidNotServed() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    bill("g1", "500").setCafeKotPunches(new ArrayList<>(List.of(punch("k1", 2))));
    Session s = onlySession();
    assertFalse(s.paidNotServed());
    assertNull(s.lastPaymentMode());
    assertNull(s.paidClaimedAt());
  }

  @Test
  void aPhonePaymentAndAClaimSayHowAndWhen() {
    table("t1", "T1", true);
    group("g1", "t1", "Vikram", 60);
    CafeTableOrder prepaid = paidUndelivered("o1", "g1");
    prepaid.getPayments().get(0).setConfirmedAt(now.minusSeconds(120));
    CafeTableOrder claim = order("o2", "g1", CafeTableOrderStatus.CUSTOMER_SAYS_PAID, "200");
    claim.setPaidClaimedAt(now.minusSeconds(30));

    Session s = onlySession();
    assertEquals("UPI", s.lastPaymentMode());
    assertEquals(now.minusSeconds(120), s.lastPaymentAt());
    assertMoney("80", s.lastPaymentAmount());
    assertEquals(now.minusSeconds(30), s.paidClaimedAt());
    assertFalse(s.paidNotServed(), "no shared bill: the prepaid order's own rule holds it");
  }

  // ---- data the earlier version (#454) stored (cafe-dine-in-ux I3)

  /** Its counter records are the bill's rounds: no phone order, no second count of food or money. */
  @Test
  void counterRecordsOfTheEarlierVersionAreNotOrders() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = bill("g1", "500");
    bill.setItems(new ArrayList<>(List.of(line(2, 2), line(1, 1))));
    bill.setCafeKotPunches(new ArrayList<>(List.of(punch("k1", 2), punch("k2", 1))));
    counterRecord("c1", "g1", bill.getId(), "punch-k1", true);
    counterRecord("c2", "g1", bill.getId(), "punch-k2", false);

    Session s = onlySession();
    assertEquals(0, s.phoneOrderCount(), "not from a phone");
    assertEquals(0, s.cookingCount(), "not a phone order in the kitchen");
    assertEquals(1, s.inKitchenCount(), "k2 only: k1's record was delivered there");
    assertEquals(3, s.itemCount(), "the bill's lines, once");
    assertEquals(0, s.waitingCount());
    assertEquals(0, s.stalledCount());
    assertMoney("500", s.amountDue());
    assertMoney("0", s.amountPaid());
    assertFalse(s.paidOnly());
  }

  /** A session it kept open after paying (purchaseId let go, settledAt) reads paid and not served. */
  @Test
  void aSessionTheEarlierVersionKeptOpenAfterPayingIsPaidNotServed() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    savedGroups.get(0).setSettledAt(now.minusSeconds(30));
    Purchase bill = paidBill("g1", "860", "k1", "k2");
    counterRecord("c1", "g1", bill.getId(), "punch-k1", true).setSettledBillId(bill.getId());
    counterRecord("c2", "g1", bill.getId(), "punch-k2", false).setSettledBillId(bill.getId());

    Session s = onlySession();
    assertTrue(s.paidNotServed());
    assertEquals(bill.getId(), s.purchaseId(), "its paid bill, found by the session id");
    assertEquals("COMPLETED", s.billStatus());
    assertMoney("0", s.amountDue());
    assertEquals(1, s.inKitchenCount());
    assertEquals(0, s.phoneOrderCount());
    assertTrue(s.paidOnly(), "Free table allowed");

    savedOrders.get(1).setDeliveredAt(now);
    assertFalse(onlySession().paidNotServed(), "delivered there: served here, still held until Free table");
  }

  /** Tables it freed (paid with the food delivered: SETTLED; or SERVED) are not taken again. */
  @Test
  void tablesTheEarlierVersionFreedStayFree() {
    table("t1", "T1", true);
    group("g1", "t1", "Rahul", 60);
    Purchase bill = paidBill("g1", "860", "k1");
    savedGroups.get(0).setPurchaseId(bill.getId());
    savedGroups.get(0).setStatus(CafeTableGroupStatus.CLOSED);
    savedGroups.get(0).setClosedReason(CafeTableSessionEnd.SETTLED);
    counterRecord("c1", "g1", bill.getId(), "punch-k1", true);
    // Paid today and served: held until Free table now, as every paid table is.
    assertFalse(onlySession().paidNotServed());

    savedGroups.get(0).setPurchaseId(null);
    savedGroups.get(0).setSettledAt(now);
    savedGroups.get(0).setClosedReason("SERVED");
    savedOrders.get(0).setDeliveredAt(null);
    assertEquals(List.of(), board.board(SHOP).tables().get(0).sessions(), "SERVED counts as freed");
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
    // One bill read, where there were two (CREATED, PENDING): it also brings today's paid bills (G1).
    verify(purchases).findCafeTableBillsHolding(eq(SHOP), any());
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

  private static CafeKotPunch punch(String key, int quantity) {
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setQuantity(quantity);
    CafeKotPunch p = new CafeKotPunch();
    p.setPunchId("punch-" + key);
    p.setIdempotencyKey(key);
    p.setDeltas(new ArrayList<>(List.of(d)));
    return p;
  }

  private static PurchaseItem line(int quantity, Integer sent) {
    PurchaseItem i = new PurchaseItem();
    i.setBaseQuantity(quantity);
    i.setKotSentQuantity(sent);
    return i;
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

  private Purchase paidBill(String groupId, String total, String... rounds) {
    Purchase bill = bill(groupId, total);
    List<CafeKotPunch> punches = new ArrayList<>();
    for (String r : rounds) {
      punches.add(punch(r, 1));
    }
    bill.setCafeKotPunches(punches);
    bill.setStatus(PurchaseStatus.COMPLETED);
    bill.setPaymentMethod("CASH");
    bill.setSoldAt(now);
    return bill;
  }

  /** As the earlier version's {@code CafeCounterOrders} stored one press: SENT, no money, on the bill. */
  private CafeTableOrder counterRecord(String id, String groupId, String billId, String punchId, boolean delivered) {
    CafeTableOrder o = order(id, groupId, CafeTableOrderStatus.SENT, "200");
    o.setCounter(true);
    o.setPurchaseId(billId);
    o.setPunchId(punchId);
    o.setIdempotencyKey("counter-" + punchId);
    o.setKotPrintedAt(now);
    o.setDeliveredAt(delivered ? now : null);
    return o;
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  @Test
  void theBoardCarriesTheServersClockSoTimersDoNotTrustTheTill() {
    table("t1", "T1", true);
    Instant before = Instant.now();
    Instant at = board.board(SHOP).serverTime();
    assertTrue(!at.isBefore(before) && !at.isAfter(Instant.now()));
  }
}
