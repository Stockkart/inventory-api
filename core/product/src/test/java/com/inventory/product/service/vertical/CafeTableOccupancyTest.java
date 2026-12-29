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

  private void openBill(Purchase p) {
    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, p.getStatus())).thenReturn(List.of(p));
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
  void paidInFullSentHoldsUntilDelivered() {
    stored(group(CafeTableGroupStatus.OPEN));
    CafeTableOrder o = paid(order(CafeTableOrderStatus.SENT, now));
    o.setPaidInFull(true);
    o.setPurchaseId("own");
    sentOrder(o);
    assertTrue(held());
    o.setDeliveredAt(now);
    assertFalse(held());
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
}
