package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.OrderVoucher;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.shopvoucher.api.ShopVouchers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeTableSessionEndTest {

  private static final String SHOP = "shop-1";

  private CafeTableOrderRepository orders;
  private MongoTemplate template;
  private CafeTableClaim claim;
  private CafeStockHoldService holds;
  private ShopVouchers vouchers;
  private CafeTableSessionEnd sessionEnd;
  private Purchase bill;

  @BeforeEach
  void setUp() {
    orders = mock(CafeTableOrderRepository.class);
    template = mock(MongoTemplate.class);
    claim = mock(CafeTableClaim.class);
    holds = mock(CafeStockHoldService.class);
    vouchers = mock(ShopVouchers.class);
    sessionEnd =
        new CafeTableSessionEnd(orders, template, claim, new CafeTablePrepaid(orders), holds, vouchers);
    CafeTableGroup group = new CafeTableGroup();
    group.setId("g1");
    group.setShopId(SHOP);
    group.setTableId("t1");
    when(template.findAndModify(any(Query.class), any(Update.class), eq(CafeTableGroup.class)))
        .thenReturn(group);
    bill = new Purchase();
    bill.setId("b1");
    bill.setShopId(SHOP);
    bill.setCafeTableGroupId("g1");
  }

  // ---- may it end

  @Test
  void settlingIsRefusedWhileAnOrderWaits() {
    CafeTableOrder waiting = order("o1", CafeTableOrderStatus.READY);
    has(waiting);
    assertEquals(
        "1 order is waiting at this table. Send or reject it first.",
        refused(() -> sessionEnd.assertCanEnd(bill)));

    has(waiting, order("o2", CafeTableOrderStatus.AWAITING_PAYMENT));
    assertEquals(
        "2 orders are waiting at this table. Send or reject them first.",
        refused(() -> sessionEnd.assertCanEnd(bill)));
  }

  @Test
  void evenAFullyPaidUnsentOrderBlocks() {
    CafeTableOrder paid = paid(order("o1", CafeTableOrderStatus.READY));
    paid.setPaidInFull(true);
    paid.setCreatedAt(Instant.now().minusSeconds(3 * 86400));
    has(paid);

    assertEquals(
        "1 order is waiting at this table. Send or reject it first.",
        refused(() -> sessionEnd.assertCanEnd(bill)));
  }

  @Test
  void settlingIsRefusedForAStalledOrder() {
    CafeTableOrder stalled = order("o1", CafeTableOrderStatus.SENT);
    stalled.setOrderNo(12);
    has(order("o2", CafeTableOrderStatus.READY), stalled);

    assertEquals(
        "Order #12 did not finish sending. Retry it or reject it first.",
        refused(() -> sessionEnd.assertCanEnd(bill)));
  }

  @Test
  void sentRejectedAndExpiredOrdersDoNotBlock() {
    CafeTableOrder expired = order("o3", CafeTableOrderStatus.READY);
    expired.setCreatedAt(Instant.now().minusSeconds(86400));
    has(sent("o1"), order("o2", CafeTableOrderStatus.REJECTED), expired);

    assertDoesNotThrow(() -> sessionEnd.assertCanEnd(bill));
    assertDoesNotThrow(() -> sessionEnd.assertCanCancel(bill));
  }

  @Test
  void cancelIsRefusedWithPrepaidMoney() {
    has(paid(sent("o1")));

    assertDoesNotThrow(() -> sessionEnd.assertCanEnd(bill));
    assertEquals(
        "Hand back the guest's payment first.", refused(() -> sessionEnd.assertCanCancel(bill)));
  }

  @Test
  void cancelIsRefusedWhileAnOrderWaitsToo() {
    has(order("o1", CafeTableOrderStatus.READY));
    assertEquals(
        "1 order is waiting at this table. Send or reject it first.",
        refused(() -> sessionEnd.assertCanCancel(bill)));
  }

  @Test
  void anOrdersOwnBillEndsNothing() {
    has(paid(order("o1", CafeTableOrderStatus.READY)));
    bill.setCafeTableOrderId("o9");
    sessionEnd.assertCanEnd(bill);
    sessionEnd.assertCanCancel(bill);
    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");

    bill.setCafeTableOrderId(null);
    bill.setCafeTableGroupId(null);
    sessionEnd.assertCanEnd(bill);
    sessionEnd.assertCanCancel(bill);
    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");

    verifyNoInteractions(orders, template, claim, holds, vouchers);
  }

  // ---- ending it

  @Test
  void endClosesTheGroupAndRejectsOnlyUnpaidOrders() {
    CafeTableOrder unpaid = order("o1", CafeTableOrderStatus.READY);
    OrderVoucher voucher = new OrderVoucher();
    voucher.setCode("TEA10");
    unpaid.setVoucher(voucher);
    CafeTableOrder paid = paid(order("o2", CafeTableOrderStatus.READY));
    CafeTableOrder sent = sent("o3");
    has(unpaid, paid, sent);

    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");

    ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> change = ArgumentCaptor.forClass(Update.class);
    verify(template).findAndModify(which.capture(), change.capture(), eq(CafeTableGroup.class));
    // Only while the session is still on this bill, or was never linked to one.
    assertEquals(
        new Document("_id", "g1").append("purchaseId", new Document("$in", Arrays.asList("b1", null))),
        which.getValue().getQueryObject());
    assertEquals(
        new Document("status", CafeTableGroupStatus.CLOSED).append("closedReason", "SETTLED"),
        change.getValue().getUpdateObject().get("$set"));
    assertEquals(CafeTableOrderStatus.REJECTED, unpaid.getStatus());
    assertEquals("u1", unpaid.getRejectedBy());
    assertEquals(CafeTableOrderStatus.READY, paid.getStatus(), "its money stays on the New tab");
    assertEquals(CafeTableOrderStatus.SENT, sent.getStatus());
    verify(orders).save(unpaid);
    verify(holds).release(SHOP, "lotA", "o1");
    verify(vouchers).release("o1");
    verify(orders, never()).save(paid);
    verify(holds, never()).release(SHOP, "lotA", "o2");
  }

  @Test
  void endTwiceIsHarmless() {
    CafeTableOrder unpaid = order("o1", CafeTableOrderStatus.READY);
    has(unpaid);

    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");
    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");

    verify(orders).save(unpaid);
    verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void aSessionThatHasAnotherBillIsLeftAlone() {
    when(template.findAndModify(any(Query.class), any(Update.class), eq(CafeTableGroup.class)))
        .thenReturn(null);
    has(order("o1", CafeTableOrderStatus.READY));

    sessionEnd.end(bill, CafeTableSessionEnd.CANCELLED, "u1");

    verify(orders, never()).save(any());
    verifyNoInteractions(claim);
  }

  @Test
  void settleAndCancelReleaseTheClaim() {
    sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1");
    sessionEnd.end(bill, CafeTableSessionEnd.CANCELLED, "u1");

    verify(claim, times(2)).release("t1", "g1");
  }

  @Test
  void anOrderThatChangedOrFailsDoesNotStopTheOthers() {
    CafeTableOrder changed = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder broken = order("o2", CafeTableOrderStatus.READY);
    CafeTableOrder fine = order("o3", CafeTableOrderStatus.READY);
    has(changed, broken, fine);
    when(orders.save(changed)).thenThrow(new OptimisticLockingFailureException("paid just now"));
    when(orders.save(broken)).thenThrow(new IllegalStateException("db"));

    assertDoesNotThrow(() -> sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1"));

    verify(holds, never()).release(anyString(), anyString(), eq("o1"));
    verify(holds).release(SHOP, "lotA", "o3");
  }

  @Test
  void endNeverThrows() {
    doThrow(new IllegalStateException("db")).when(claim).release(anyString(), anyString());
    assertDoesNotThrow(() -> sessionEnd.end(bill, CafeTableSessionEnd.SETTLED, "u1"));
  }

  // ---- helpers

  private void has(CafeTableOrder... list) {
    when(orders.findByGroupId("g1")).thenReturn(List.of(list));
  }

  private static CafeTableOrder order(String id, CafeTableOrderStatus status) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setGroupId("g1");
    o.setStatus(status);
    o.setCreatedAt(Instant.now());
    PurchaseItem cake = new PurchaseItem();
    cake.setStockRef("inventory:lotA");
    cake.setBaseQuantity(1);
    o.setItems(List.of(cake));
    return o;
  }

  private static CafeTableOrder sent(String id) {
    CafeTableOrder o = order(id, CafeTableOrderStatus.SENT);
    o.setPurchaseId("b1");
    return o;
  }

  private static CafeTableOrder paid(CafeTableOrder o) {
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setMode("UPI");
    p.setAmount(new BigDecimal("50"));
    o.getPayments().add(p);
    return o;
  }

  private static String refused(Runnable work) {
    return assertThrows(ValidationException.class, work::run).getMessage();
  }
}
