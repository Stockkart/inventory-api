package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CafeCounterOrdersTest {

  private static final String SHOP = "shop-1";

  private final CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
  private final CafeTableGroupRepository groups = mock(CafeTableGroupRepository.class);
  private final PurchaseRepository purchases = mock(PurchaseRepository.class);
  private final CafeQrOrderService orderService = mock(CafeQrOrderService.class);
  private final CafeCounterOrders counter = new CafeCounterOrders(orders, groups, purchases, orderService);
  private final Purchase bill = new Purchase();

  @BeforeEach
  void setUp() {
    CafeTableGroup group = new CafeTableGroup();
    group.setId("g1");
    group.setShopId(SHOP);
    group.setTableId("t1");
    group.setCustomerName("Sawan");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group));
    bill.setId("b1");
    bill.setShopId(SHOP);
    bill.setCafeTableGroupId("g1");
    bill.setTableLabel("table-3");
    bill.setTokenNo("12");
    bill.setItems(new ArrayList<>(List.of(line("menu:tea", 3, "less sugar"), line("menu:naan", 2, null))));
    when(purchases.findById("b1")).thenReturn(Optional.of(bill));
    when(orderService.nextOrderNo(SHOP)).thenReturn(7);
  }

  @Test
  void aPressIsListedAsASentOrderOfOnlyWhatItSent() {
    punched("k1", delta("menu:tea", 1, "less sugar"));

    counter.record(SHOP, "b1", "k1");

    CafeTableOrder o = inserted();
    assertEquals(CafeTableOrderStatus.SENT, o.getStatus());
    assertTrue(o.isCounter());
    assertEquals(List.of("table-3", "Sawan", "12", "b1"),
        List.of(o.getTableName(), o.getCustomerName(), o.getTokenNo(), o.getPurchaseId()));
    assertEquals(1, o.getItems().size());
    PurchaseItem tea = o.getItems().get(0);
    assertEquals(1, tea.getBaseQuantity());
    assertEquals(0, BigDecimal.ONE.compareTo(tea.getQuantity()));
    assertEquals("less sugar", tea.getNote());
    assertEquals(3, bill.getItems().get(0).getBaseQuantity(), "the bill's own line is untouched");
  }

  @Test
  void aRepeatOrAnEmptyPressListsNothing() {
    counter.record(SHOP, "b1", "nothing-new");
    punched("k1", delta("menu:tea", 1, null));
    when(orders.findByShopIdAndIdempotencyKey(SHOP, "counter-p-k1")).thenReturn(Optional.of(new CafeTableOrder()));
    counter.record(SHOP, "b1", "k1");

    verify(orders, never()).insert(any(CafeTableOrder.class));
  }

  @Test
  void aGuestOrdersPressListsOnlyWhatTheCounterAdded() {
    CafeTableOrder guest = order("menu:naan", 2);
    guest.setPunchId("x");
    session(guest);
    punched("qr-x", delta("menu:naan", 2, null));
    counter.record(SHOP, "b1", "qr-x");
    verify(orders, never()).insert(any(CafeTableOrder.class));

    punched("qr-x", delta("menu:naan", 2, null), delta("menu:tea", 1, null));
    counter.record(SHOP, "b1", "qr-x");
    assertEquals("menu:tea", inserted().getItems().get(0).getSellableRef());
  }

  @Test
  void dishesTakenBackLeaveTheNewestCookingOrderOnce() {
    CafeTableOrder served = order("menu:tea", 1);
    served.setCounter(true);
    served.setDeliveredAt(Instant.now());
    CafeTableOrder older = order("menu:tea", 2);
    older.setCounter(true);
    older.setCreatedAt(Instant.now().minusSeconds(60));
    CafeTableOrder newer = order("menu:tea", 1);
    newer.setCounter(true);
    session(served, older, newer);
    punched("k2", delta("menu:tea", -2, null));

    counter.record(SHOP, "b1", "k2");
    counter.record(SHOP, "b1", "k2");

    assertEquals(CafeTableOrderStatus.REJECTED, newer.getStatus());
    assertEquals(CafeTableOrderStatus.SENT, older.getStatus());
    assertEquals(1, older.getItems().get(0).getBaseQuantity());
    assertEquals(1, served.getItems().get(0).getBaseQuantity());
  }

  private CafeTableOrder inserted() {
    ArgumentCaptor<CafeTableOrder> saved = ArgumentCaptor.forClass(CafeTableOrder.class);
    verify(orders).insert(saved.capture());
    return saved.getValue();
  }

  private void session(CafeTableOrder... list) {
    when(orders.findByGroupId("g1")).thenReturn(List.of(list));
  }

  private void punched(String key, CafeKotPunchDelta... deltas) {
    CafeKotPunch punch = new CafeKotPunch();
    punch.setPunchId("p-" + key);
    punch.setIdempotencyKey(key);
    punch.setDeltas(List.of(deltas));
    punch.setCreatedAt(Instant.now());
    bill.setCafeKotPunches(List.of(punch));
  }

  private static CafeKotPunchDelta delta(String ref, int quantity, String note) {
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setSellableRef(ref);
    d.setQuantity(quantity);
    d.setNote(note);
    return d;
  }

  private static PurchaseItem line(String ref, int quantity, String note) {
    PurchaseItem i = new PurchaseItem();
    i.setSellableRef(ref);
    i.setBaseQuantity(quantity);
    i.setQuantity(BigDecimal.valueOf(quantity));
    i.setNote(note);
    return i;
  }

  private static CafeTableOrder order(String ref, int quantity) {
    CafeTableOrder o = new CafeTableOrder();
    o.setGroupId("g1");
    o.setStatus(CafeTableOrderStatus.SENT);
    o.setItems(new ArrayList<>(List.of(line(ref, quantity, null))));
    o.setCreatedAt(Instant.now());
    return o;
  }
}
