package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CafeTableOccupancyTest {

  private static final String SHOP = "shop-1";

  private final Instant now = Instant.now();
  private final Instant yesterday =
      CafeHoldPolicy.today().atStartOfDay(CafeHoldPolicy.BUSINESS_ZONE).toInstant().minusSeconds(60);

  private CafeTableGroupRepository groups;
  private CafeTableOrderRepository orders;
  private PurchaseRepository purchases;
  private CafeTableOccupancy occupancy;

  @BeforeEach
  void setUp() {
    groups = mock(CafeTableGroupRepository.class);
    orders = mock(CafeTableOrderRepository.class);
    purchases = mock(PurchaseRepository.class);
    occupancy = new CafeTableOccupancy(groups, orders, purchases);
  }

  private static CafeTableGroup group(CafeTableGroupStatus status) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId("g1");
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setStatus(status);
    return g;
  }

  private void stored(CafeTableGroup g) {
    when(groups.findAllById(any())).thenReturn(List.of(g));
  }

  private static Purchase bill(PurchaseStatus status, int items) {
    Purchase p = new Purchase();
    p.setId("p1");
    p.setShopId(SHOP);
    p.setCafeTableGroupId("g1");
    p.setStatus(status);
    p.setItems(new ArrayList<>());
    for (int i = 0; i < items; i++) {
      p.getItems().add(new PurchaseItem());
    }
    return p;
  }

  /** A bill the one bill read returns: an open one, or one paid today (G1). */
  private void openBill(Purchase p) {
    when(purchases.findCafeTableBillsHolding(eq(SHOP), any())).thenReturn(List.of(p));
  }

  /** A bill paid at {@code soldAt} with the given kitchen rounds. */
  private static Purchase paidBill(Instant soldAt, CafeKotPunch... rounds) {
    Purchase p = bill(PurchaseStatus.COMPLETED, 2);
    p.setSoldAt(soldAt);
    p.setCafeKotPunches(new ArrayList<>(List.of(rounds)));
    return p;
  }

  private static CafeKotPunch round(String key, int quantity, Instant servedAt) {
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setQuantity(quantity);
    CafeKotPunch p = new CafeKotPunch();
    p.setPunchId("punch-" + key);
    p.setIdempotencyKey(key);
    p.setDeltas(List.of(d));
    p.setServedAt(servedAt);
    return p;
  }

  /** As the payment leaves it: {@code CafeTableSessionEnd} closes the session as SETTLED. */
  private static CafeTableGroup settled() {
    CafeTableGroup g = group(CafeTableGroupStatus.CLOSED);
    g.setClosedReason(CafeTableSessionEnd.SETTLED);
    g.setPurchaseId("p1");
    return g;
  }

  private static CafeTableOrder order(CafeTableOrderStatus status, Instant createdAt) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId("o1");
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(status);
    o.setCreatedAt(createdAt);
    return o;
  }

  private static CafeTableOrder paid(CafeTableOrder o) {
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(BigDecimal.TEN);
    o.getPayments().add(p);
    return o;
  }

  private void openOrder(CafeTableOrder o) {
    when(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(SHOP, CafeTableOrderStatus.OPEN))
        .thenReturn(List.of(o));
  }

  private void sentOrder(CafeTableOrder o) {
    when(orders.findByShopIdAndStatusAndCreatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.SENT), any()))
        .thenReturn(List.of(o));
  }

  private boolean held() {
    return !occupancy.holding(SHOP, "t1").isEmpty();
  }

  @Test
  void openBillWithItemsHoldsEvenWhenGroupClosed() {
    stored(group(CafeTableGroupStatus.CLOSED));
    openBill(bill(PurchaseStatus.PENDING, 1));
    assertTrue(held());
    assertEquals("p1", occupancy.holdingByTable(SHOP).get("t1").get(0).bill().getId());
    assertTrue(occupancy.holding(SHOP, "t2").isEmpty());
  }

  @Test
  void emptyBillDoesNotHold() {
    stored(group(CafeTableGroupStatus.OPEN));
    openBill(bill(PurchaseStatus.CREATED, 0));
    assertFalse(held());
  }

  @Test
  void oldOpenGroupWithCompletedBillIsFree() {
    CafeTableGroup g = group(CafeTableGroupStatus.OPEN);
    g.setPurchaseId("p1");
    stored(g);
    when(purchases.findAllById(any())).thenReturn(List.of(bill(PurchaseStatus.COMPLETED, 2)));
    openOrder(order(CafeTableOrderStatus.READY, now));
    assertFalse(held());
  }

  @Test
  void expiredUnpaidOrderDoesNotHold() {
    stored(group(CafeTableGroupStatus.OPEN));
    openOrder(order(CafeTableOrderStatus.AWAITING_PAYMENT, now.minus(Duration.ofMinutes(6))));
    assertFalse(held());
  }

  @Test
  void paidUnsentOrderFromYesterdayHolds() {
    stored(group(CafeTableGroupStatus.OPEN));
    openOrder(paid(order(CafeTableOrderStatus.READY, yesterday)));
    assertTrue(held());
  }

  @Test
  void stalledSentOrderHolds() {
    stored(group(CafeTableGroupStatus.OPEN));
    sentOrder(order(CafeTableOrderStatus.SENT, yesterday));
    assertTrue(held());
  }

  @Test
  void paidInFullSentHoldsServedOrNot() {
    stored(group(CafeTableGroupStatus.OPEN));
    CafeTableOrder o = paid(order(CafeTableOrderStatus.SENT, now));
    o.setPaidInFull(true);
    o.setPurchaseId("own");
    sentOrder(o);
    assertTrue(held());
    o.setDeliveredAt(now);
    assertTrue(held(), "served: the table stays until Free table");
  }


  @Test
  void yesterdaysPaidOrderDoesNotHold() {
    stored(group(CafeTableGroupStatus.OPEN));
    CafeTableOrder o = paid(order(CafeTableOrderStatus.SENT, yesterday));
    o.setPaidInFull(true);
    o.setPurchaseId("own");
    sentOrder(o);
    assertFalse(held());
  }

  @Test
  void anExpiredOrdersGroupIsNotRead() {
    // Not yesterday: just after midnight that is still inside the order's window.
    openOrder(order(CafeTableOrderStatus.AWAITING_PAYMENT, now.minusSeconds(3600)));
    assertFalse(held());
    verify(groups, never()).findAllById(any());
  }

  @Test
  void cancelledBillEndsTheSession() {
    CafeTableGroup g = group(CafeTableGroupStatus.OPEN);
    g.setPurchaseId("p1");
    stored(g);
    when(purchases.findAllById(any())).thenReturn(List.of(bill(PurchaseStatus.CANCELLED, 2)));
    openOrder(order(CafeTableOrderStatus.READY, now));
    assertFalse(held());
  }

  @Test
  void closedGroupWithOnlyAWaitingOrderIsFree() {
    stored(group(CafeTableGroupStatus.CLOSED));
    openOrder(order(CafeTableOrderStatus.READY, now));
    assertFalse(held());
  }

  // ---- a paid table stays taken until its food is served (cafe-dine-in-ux G1-G5)

  @Test
  void paidWithFoodNotServedHolds() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, null)));
    assertTrue(held());
    CafeTableOccupancy.Session s = occupancy.holding(SHOP, "t1").get(0);
    assertEquals("p1", s.bill().getId());
    assertTrue(CafeTableOccupancy.isPaidNotServed(s, now));
    assertTrue(CafeTableOccupancy.hasEnded(s.group(), s.bill()), "no more orders onto a paid session");
  }

  @Test
  void paidAndServedStaysUntilFreeTable() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, now), round("k2", 1, now)));
    assertTrue(held(), "owner, 1 Jan 2027: always give the Free table option");
    CafeTableOccupancy.Session s = occupancy.holding(SHOP, "t1").get(0);
    assertFalse(CafeTableOccupancy.isPaidNotServed(s, now), "served: nothing left in the kitchen");
  }


  @Test
  void servedBeforeOneMoreRoundStillHolds() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, now), round("k2", 1, null)));
    assertTrue(held());
  }

  @Test
  void paidWithNothingSentStaysUntilFreeTable() {
    stored(settled());
    openBill(paidBill(now));
    assertTrue(held());
  }


  @Test
  void aRoundThatOnlyCancelledIsNothingToServe() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, now), round("k2", -1, null)));
    CafeTableOccupancy.Session s = occupancy.holding(SHOP, "t1").get(0);
    assertFalse(CafeTableOccupancy.isPaidNotServed(s, now));
  }


  @Test
  void freeTableFreesAPaidTable() {
    CafeTableGroup g = settled();
    g.setClosedReason("CASHIER");
    stored(g);
    openBill(paidBill(now, round("k1", 2, null)));
    assertFalse(held());
  }

  @Test
  void stillOpenSessionWithAPaidBillHolds() {
    // The payment's tidy-up runs after the sale and may not have closed the session yet.
    CafeTableGroup g = group(CafeTableGroupStatus.OPEN);
    g.setPurchaseId("p1");
    stored(g);
    openBill(paidBill(now, round("k1", 2, null)));
    assertTrue(held());
  }

  @Test
  void paidYesterdayFreesTheNextDay() {
    stored(settled());
    openBill(paidBill(yesterday, round("k1", 2, null)));
    assertFalse(held());
  }

  @Test
  void phoneOrderPaidAtTheCounterHoldsUntilFreeTable() {
    stored(settled());
    // A phone order's round is never marked on the bill: its order is delivered instead.
    openBill(paidBill(now, round("qr-o1", 2, null)));
    CafeTableOrder o = order(CafeTableOrderStatus.SENT, now);
    o.setPurchaseId("p1");
    sentOrder(o);
    assertTrue(held());
    o.setDeliveredAt(now);
    assertTrue(held(), "served: the table stays until Free table");
  }


  @Test
  void prepaidPhoneOrderWithoutASharedBillIsUnchanged() {
    stored(group(CafeTableGroupStatus.OPEN));
    CafeTableOrder o = paid(order(CafeTableOrderStatus.SENT, now));
    o.setPaidInFull(true);
    o.setPurchaseId("own");
    sentOrder(o);
    CafeTableOccupancy.Session s = occupancy.holding(SHOP, "t1").get(0);
    assertFalse(CafeTableOccupancy.isPaidNotServed(s, now));
    o.setDeliveredAt(now);
    assertTrue(held(), "served: the table stays until Free table");
  }


  // ---- data the earlier version (#454) stored (cafe-dine-in-ux I3)

  /** It kept a session open after paying, without the bill: paid and not served, over for ordering. */
  private static CafeTableGroup keptOpenAfterPaying() {
    CafeTableGroup g = group(CafeTableGroupStatus.OPEN);
    g.setSettledAt(Instant.now());
    return g;
  }

  /** One counter record per Print KOT press: SENT, no money, on the bill, never a guest's. */
  private static CafeTableOrder counterRecord(String punchId, Instant deliveredAt) {
    CafeTableOrder o = order(CafeTableOrderStatus.SENT, Instant.now());
    o.setCounter(true);
    o.setPurchaseId("p1");
    o.setSettledBillId("p1");
    o.setPunchId(punchId);
    o.setDeliveredAt(deliveredAt);
    return o;
  }

  @Test
  void aSessionKeptOpenAfterPayingHoldsUntilFreeTable() {
    stored(keptOpenAfterPaying());
    openBill(paidBill(now, round("k1", 2, null)));
    sentOrder(counterRecord("punch-k1", null));
    CafeTableOccupancy.Session s = occupancy.holding(SHOP, "t1").get(0);
    assertTrue(CafeTableOccupancy.isPaidNotServed(s, now));
    assertTrue(CafeTableOccupancy.hasEnded(s.group(), null), "no more orders, bills, moves or merges");

    sentOrder(counterRecord("punch-k1", now));
    assertTrue(held(), "delivered under the earlier version: served, still held until Free table");
  }


  @Test
  void aSessionKeptOpenAfterPayingFreesTheNextDay() {
    stored(keptOpenAfterPaying());
    openBill(paidBill(yesterday, round("k1", 2, null)));
    sentOrder(counterRecord("punch-k1", null));
    assertFalse(held());
  }

  @Test
  void aCounterRecordNeverHoldsATableByItself() {
    stored(group(CafeTableGroupStatus.OPEN));
    sentOrder(counterRecord("punch-k1", null));
    assertFalse(held());
  }

  @Test
  void closedAsServedStaysFree() {
    CafeTableGroup g = settled();
    g.setClosedReason("SERVED");
    stored(g);
    openBill(paidBill(now, round("k1", 2, null)));
    assertFalse(held());
  }

  @Test
  void paidAfterEveryRecordWasDeliveredStaysUntilFreeTable() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, null)));
    sentOrder(counterRecord("punch-k1", now));
    assertTrue(held());
  }


  @Test
  void aRoundSentAfterTheUpgradeHasNoRecordAndStillHolds() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, null), round("k2", 1, null)));
    sentOrder(counterRecord("punch-k1", now));
    assertTrue(held(), "k2 is ours: in the kitchen until Served");
  }

  @Test
  void theOpenBillAndTodaysPaidBillsAreOneRead() {
    stored(settled());
    openBill(paidBill(now, round("k1", 2, null)));
    occupancy.holdingByTable(SHOP);
    verify(purchases).findCafeTableBillsHolding(SHOP, CafeTableOccupancy.dayStart(now));
    verify(purchases, never()).findByShopIdAndStatusAndCafeTableGroupIdNotNull(any(), any());
    verify(purchases, never()).findAllById(any());
  }
}
