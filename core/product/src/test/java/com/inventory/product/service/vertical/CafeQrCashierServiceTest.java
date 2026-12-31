package com.inventory.product.service.vertical;

import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.plan.api.Entitlements;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.OrderVoucher;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.CafeQrPaymentRequest;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.rest.dto.response.CafeQrCashierOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrKitchenResponse;
import com.inventory.product.rest.dto.response.CafeQrKotResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import com.inventory.shopvoucher.api.ShopVouchers;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeQrCashierServiceTest {

  private static final String SHOP = "shop-1";

  private CafeTableOrderRepository orders;
  private CafeTableGroupRepository groups;
  private CafeQrSettingsRepository settingsRepo;
  private PurchaseRepository purchases;
  private PurchaseTargetedWriter writer;
  private PurchaseMapper mapper;
  private MongoTemplate template;
  private CafeStockHoldService holds;
  private CafeQrOrderService orderService;
  private CheckoutService checkout;
  private QuotationCreateOrchestrator tokens;
  private CustomerDirectory customers;
  private CafeKotService kot;
  private CafeTableClaim claim;
  private ShopVouchers vouchers;
  private CafeQrCashierService service;
  private CafeQrSettings settings;
  private BigDecimal orderAmount = new BigDecimal("231");

  @BeforeEach
  void setUp() {
    orders = mock(CafeTableOrderRepository.class);
    groups = mock(CafeTableGroupRepository.class);
    settingsRepo = mock(CafeQrSettingsRepository.class);
    purchases = mock(PurchaseRepository.class);
    writer = mock(PurchaseTargetedWriter.class);
    mapper = mock(PurchaseMapper.class);
    template = mock(MongoTemplate.class);
    holds = mock(CafeStockHoldService.class);
    orderService = mock(CafeQrOrderService.class);
    checkout = mock(CheckoutService.class);
    tokens = mock(QuotationCreateOrchestrator.class);
    customers = mock(CustomerDirectory.class);
    kot = mock(CafeKotService.class);
    claim = mock(CafeTableClaim.class);
    vouchers = mock(ShopVouchers.class);
    service =
        new CafeQrCashierService(
            orders, groups, mock(CafeTableRepository.class), settingsRepo, purchases, writer, template,
            holds, orderService, checkout,
            new CafeTableBills(
                mock(CafeTableRepository.class), groups, settingsRepo, purchases, mapper, template,
                mock(CafeTableOccupancy.class), claim, checkout,
                mock(QuotationService.class), tokens, customers, mock(Entitlements.class),
                new CafeTablePrepaid(orders)),
            customers, kot, new CafeTablePrepaid(orders), claim,
            new CafeTableSessionEnd(orders, template, claim, new CafeTablePrepaid(orders), holds, vouchers));
    settings = new CafeQrSettings();
    settings.setPaymentTiming(CafePaymentTiming.PAY_FIRST);
    when(settingsRepo.findById(SHOP)).thenReturn(Optional.of(settings));
    when(orderService.amountOf(any())).thenAnswer(i -> orderAmount);
    when(orders.save(any(CafeTableOrder.class))).thenAnswer(i -> i.getArgument(0));
    when(customers.findByPhones(anyString(), any())).thenReturn(Map.of());
    when(holds.liveOrderIdsByLot(anyString(), any())).thenReturn(Map.of());
    when(template.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
  }

  private static PurchaseItem item(String stockRef, int qty) {
    PurchaseItem i = new PurchaseItem();
    i.setName("Cake");
    i.setStockRef(stockRef);
    i.setBaseQuantity(qty);
    i.setPriceToRetail(new BigDecimal("100"));
    return i;
  }

  private CafeTableOrder order(String id, CafeTableOrderStatus status) {
    CafeTableOrder o = new CafeTableOrder();
    o.setId(id);
    o.setShopId(SHOP);
    o.setTableId("t1");
    o.setTableName("T1");
    o.setGroupId("g1");
    o.setCustomerName("Asha");
    o.setCustomerPhone("9876543210");
    o.setStatus(status);
    o.setItems(new ArrayList<>(List.of(item("inventory:lotA", 1))));
    when(orders.findByIdAndShopId(id, SHOP)).thenReturn(Optional.of(o));
    return o;
  }

  private static CafeQrPaymentRequest pay(String mode, String amount) {
    CafeQrPaymentRequest r = new CafeQrPaymentRequest();
    r.setMode(mode);
    r.setAmount(new BigDecimal(amount));
    return r;
  }

  private static CafeTableGroup group(String id, String table, String purchaseId) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(SHOP);
    g.setTableId(table);
    g.setStatus(CafeTableGroupStatus.OPEN);
    g.setPurchaseId(purchaseId);
    g.setCustomerName("Asha");
    g.setCustomerPhone("9876543210");
    return g;
  }

  // ---- money

  @Test
  void payFirstOrderBecomesReadyOnlyOnceThePaymentsCoverTheAmount() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    CafeQrCashierOrderResponse half = service.addPayment(SHOP, "u1", "o1", pay("CASH", "100"));
    assertEquals(CafeTableOrderStatus.AWAITING_PAYMENT, half.getStatus());
    assertEquals(0, new BigDecimal("131").compareTo(half.getBalance()), "collect 131 more");
    CafeQrCashierOrderResponse full = service.addPayment(SHOP, "u1", "o1", pay("UPI", "131"));
    assertEquals(CafeTableOrderStatus.READY, full.getStatus());
    assertEquals(0, BigDecimal.ZERO.compareTo(full.getBalance()));
  }

  @Test
  void aPaymentAfterTheHoldRanOutAndTheItemSoldIsStillRecordedAndFlaggedSoldOut() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    doThrow(new BaseException(ErrorCode.INSUFFICIENT_STOCK, "Cake: sold out"))
        .when(orderService).claimAll(anyString(), anyString(), any(), any(), any(Instant.class));

    CafeQrCashierOrderResponse r = service.addPayment(SHOP, "u1", "o1", pay("UPI", "231"));

    assertEquals(true, r.isSoldOut());
    assertEquals(0, new BigDecimal("231").compareTo(r.getPaid()), "the money is recorded");
    // and it can be handed back through the ordinary refund
    CafeQrCashierOrderResponse back = service.addRefund(SHOP, "u1", "o1", pay("UPI", "231"));
    assertEquals(0, BigDecimal.ZERO.compareTo(back.getPaid()));
  }

  @Test
  void aCustomerSaysPaidOrderIsConfirmedByThePayment() {
    order("o1", CafeTableOrderStatus.CUSTOMER_SAYS_PAID);
    assertEquals(CafeTableOrderStatus.READY, service.addPayment(SHOP, "u1", "o1", pay("UPI", "231")).getStatus());
  }

  @Test
  void aPayLastOrderStaysReadyAndTakingMoneyKeepsTheHold() {
    settings.setPaymentTiming(CafePaymentTiming.PAY_LAST);
    order("o1", CafeTableOrderStatus.READY);
    assertEquals(CafeTableOrderStatus.READY, service.addPayment(SHOP, "u1", "o1", pay("CASH", "50")).getStatus());
    verify(orderService).claimAll(eq(SHOP), eq("o1"), eq(Map.of("lotA", 1)), any(), any(Instant.class));
  }

  @Test
  void badAmountsAndModesAreRefused() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay("CASH", "0")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay("CASH", "-5")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay("CASH", "10.123")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay("BITCOIN", "10")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay(null, "10")));
  }

  @Test
  void aSentOrRejectedOrderTakesNoMorePayments() {
    order("s", CafeTableOrderStatus.SENT);
    order("r", CafeTableOrderStatus.REJECTED);
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "s", pay("CASH", "10")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "r", pay("CASH", "10")));
  }

  @Test
  void aRefundCannotExceedWhatWasPaidAndCanFollowAnyStatus() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.REJECTED);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("231"));
    o.getPayments().add(p);
    assertThrows(ValidationException.class, () -> service.addRefund(SHOP, "u1", "o1", pay("CASH", "300")));
    CafeQrCashierOrderResponse r = service.addRefund(SHOP, "u1", "o1", pay("CASH", "231"));
    assertEquals(0, BigDecimal.ZERO.compareTo(r.getBalance()), "nothing left to return");
  }

  @Test
  void rejectingAPaidOrderShowsTheMoneyToReturnAndReleasesTheHolds() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("231"));
    o.getPayments().add(p);
    CafeQrCashierOrderResponse r = service.reject(SHOP, "u1", "o1", "out of stock");
    assertEquals(CafeTableOrderStatus.REJECTED, r.getStatus());
    assertEquals(0, new BigDecimal("-231").compareTo(r.getBalance()), "return 231");
    verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void editingAPaidOrderUpToAHigherAmountAsksForTheDifference() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("231"));
    o.getPayments().add(p);
    orderAmount = new BigDecimal("300");
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item("inventory:lotA", 2)));
    CafeQrCashierOrderResponse r = service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest());
    assertEquals(CafeTableOrderStatus.AWAITING_PAYMENT, r.getStatus());
    assertEquals(0, new BigDecimal("69").compareTo(r.getBalance()), "collect 69 more");
  }

  @Test
  void editingDownAfterPaymentShowsAmountToReturnAndDropsReleasedLots() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("231"));
    o.getPayments().add(p);
    orderAmount = new BigDecimal("100");
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item(null, 1)));
    CafeQrCashierOrderResponse r = service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest());
    assertEquals(CafeTableOrderStatus.READY, r.getStatus());
    assertEquals(0, new BigDecimal("-131").compareTo(r.getBalance()), "return 131");
    verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void anEditThatCannotGetStockChangesNothing() {
    order("o1", CafeTableOrderStatus.READY);
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item("inventory:lotA", 9)));
    doThrow(new BaseException(ErrorCode.INSUFFICIENT_STOCK, "Cake: sold out"))
        .when(orderService).claimAll(anyString(), anyString(), any(), any(), any());
    assertThrows(BaseException.class, () -> service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest()));
    verify(orders, never()).save(any(CafeTableOrder.class));
  }

  // ---- move / merge / close

  @Test
  void anOrderMovesOnlyToAnOpenSessionAtTheSameTable() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(group("g2", "t1", null)));
    when(groups.findByIdAndShopId("g3", SHOP)).thenReturn(Optional.of(group("g3", "other", null)));
    CafeTableGroup closed = group("g4", "t1", null);
    closed.setStatus(CafeTableGroupStatus.CLOSED);
    when(groups.findByIdAndShopId("g4", SHOP)).thenReturn(Optional.of(closed));
    assertThrows(ValidationException.class, () -> service.move(SHOP, "o1", "g3"));
    assertThrows(ValidationException.class, () -> service.move(SHOP, "o1", "g4"));
    assertEquals("g2", service.move(SHOP, "o1", "g2").getGroupId());
    assertEquals("g2", o.getGroupId());
  }

  @Test
  void mergingMovesOrdersAndClosesTheSourceAndRefusesAcrossTables() {
    CafeTableGroup src = group("g1", "t1", null);
    CafeTableGroup dst = group("g2", "t1", null);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(src));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(dst));
    when(groups.findByIdAndShopId("g9", SHOP)).thenReturn(Optional.of(group("g9", "t2", null)));
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(orders.findByGroupId("g1")).thenReturn(List.of(o));
    assertThrows(ValidationException.class, () -> service.mergeGroups(SHOP, "g1", "g1"));
    assertThrows(ValidationException.class, () -> service.mergeGroups(SHOP, "g1", "g9"));
    service.mergeGroups(SHOP, "g1", "g2");
    assertEquals("g2", o.getGroupId());
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
  }

  @Test
  void mergingTwoBillsMovesTheLinesAndCancelsTheSourceBill() {
    CafeTableGroup src = group("g1", "t1", "pa");
    CafeTableGroup dst = group("g2", "t1", "pb");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(src));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(dst));
    Purchase a = bill("pa", "qr:o1:0");
    Purchase b = bill("pb", "qr:o2:0");
    when(purchases.findById("pa")).thenReturn(Optional.of(a));
    when(purchases.findById("pb")).thenReturn(Optional.of(b));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    when(writer.cancelIfUnchanged(eq(SHOP), any())).thenReturn(true);
    when(groups.findById("g2")).thenReturn(Optional.of(dst));
    when(orders.findByGroupId("g1")).thenReturn(List.of());
    service.mergeGroups(SHOP, "g1", "g2");
    assertEquals(2, b.getItems().size());
    verify(writer).cancelIfUnchanged(SHOP, a);
  }

  @Test
  void aSourceBillCancelledByAnotherPressJustAfterTheReadIsLeftAlone() {
    mergeableSessions(PurchaseStatus.CREATED, PurchaseStatus.CREATED);
    Purchase open = bill("pa", "x");
    open.setStatus(PurchaseStatus.CREATED);
    Purchase gone = bill("pa", "x");
    gone.setStatus(PurchaseStatus.CANCELLED);
    // Open at the first read, at the copy and after the failed cancel; cancelled at the recopy.
    when(purchases.findById("pa"))
        .thenReturn(Optional.of(open), Optional.of(open), Optional.of(open), Optional.of(gone));
    when(writer.cancelIfUnchanged(eq(SHOP), any())).thenReturn(false);

    service.mergeGroups(SHOP, "g1", "g2");

    verify(writer).cancelIfUnchanged(eq(SHOP), any());
  }

  private Purchase storedBill(String id, PurchaseStatus status) {
    Purchase p = bill(id, "x");
    p.setStatus(status);
    when(purchases.findById(id)).thenReturn(Optional.of(p));
    return p;
  }

  private void mergeableSessions(PurchaseStatus source, PurchaseStatus target) {
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "pa")));
    CafeTableGroup dst = group("g2", "t1", "pb");
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(dst));
    when(groups.findById("g2")).thenReturn(Optional.of(dst));
    storedBill("pa", source);
    storedBill("pb", target);
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
  }

  @Test
  void anOrderCannotMoveToASessionWhoseBillIsSettledOrCancelled() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(group("g2", "t1", "pb")));
    for (PurchaseStatus ended : List.of(PurchaseStatus.COMPLETED, PurchaseStatus.CANCELLED)) {
      storedBill("pb", ended);
      assertThrows(ValidationException.class, () -> service.move(SHOP, "o1", "g2"));
    }
    assertEquals("g1", o.getGroupId());
    verify(orders, never()).save(any());
  }

  @Test
  void aSettledSessionIsNeverMergedNorMergedInto() {
    mergeableSessions(PurchaseStatus.COMPLETED, PurchaseStatus.CREATED);
    assertThrows(ValidationException.class, () -> service.mergeGroups(SHOP, "g1", "g2"));
    mergeableSessions(PurchaseStatus.CREATED, PurchaseStatus.COMPLETED);
    assertThrows(ValidationException.class, () -> service.mergeGroups(SHOP, "g1", "g2"));
    mergeableSessions(PurchaseStatus.CREATED, PurchaseStatus.CANCELLED);
    assertThrows(ValidationException.class, () -> service.mergeGroups(SHOP, "g1", "g2"));

    verify(writer, never()).writeCart(anyString(), any(), any());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void aCancelledSourceBillIsNeverPutOnTheTarget() {
    mergeableSessions(PurchaseStatus.CANCELLED, PurchaseStatus.CREATED);
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(group("g2", "t1", null)));

    service.mergeGroups(SHOP, "g1", "g2");

    verify(template, never())
        .findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableGroup.class));
  }

  @Test
  void aSourceBillSettledDuringTheMergeIsNotCancelledAndTheCashierIsTold() {
    mergeableSessions(PurchaseStatus.CREATED, PurchaseStatus.CREATED);
    Purchase open = bill("pa", "x");
    open.setStatus(PurchaseStatus.CREATED);
    Purchase settled = bill("pa", "x");
    settled.setStatus(PurchaseStatus.COMPLETED);
    // Read as the session's bill, then by the copy, then again after the cancel matched nothing.
    when(purchases.findById("pa"))
        .thenReturn(Optional.of(open), Optional.of(open), Optional.of(settled));
    when(writer.cancelIfUnchanged(eq(SHOP), any())).thenReturn(false);

    BaseException told = assertThrows(BaseException.class, () -> service.mergeGroups(SHOP, "g1", "g2"));

    assertEquals(ErrorCode.BILL_NOT_OPEN, told.getErrorCode());
  }

  @Test
  void anItemAddedDuringTheMergeIsCopiedBeforeTheSourceIsCancelled() {
    mergeableSessions(PurchaseStatus.CREATED, PurchaseStatus.CREATED);
    Purchase first = bill("pa", "qr:o1:0");
    Purchase grown = bill("pa", "qr:o1:0");
    grown.getItems().addAll(bill("pa", "late").getItems());
    Purchase target = bill("pb", "qr:o2:0");
    when(purchases.findById("pa"))
        .thenReturn(Optional.of(first), Optional.of(first), Optional.of(grown));
    when(purchases.findById("pb")).thenReturn(Optional.of(target));
    when(writer.cancelIfUnchanged(eq(SHOP), any())).thenReturn(false, true);

    service.mergeGroups(SHOP, "g1", "g2");

    assertEquals(
        List.of("qr:o2:0", "qr:o1:0", "late"),
        target.getItems().stream().map(PurchaseItem::getLineRef).toList());
    verify(writer, times(2)).cancelIfUnchanged(eq(SHOP), any());
  }

  @Test
  void endedSessionsAreNotOfferedForMoveOrMerge() {
    List<CafeTableGroup> open = new ArrayList<>();
    List<Purchase> theirBills = new ArrayList<>();
    for (PurchaseStatus status :
        List.of(
            PurchaseStatus.CREATED, PurchaseStatus.PENDING, PurchaseStatus.COMPLETED,
            PurchaseStatus.CANCELLED)) {
      open.add(group("g-" + status, "t1", "b-" + status));
      Purchase b = storedBill("b-" + status, status);
      b.setCafeTableGroupId("g-" + status);
      theirBills.add(b);
    }
    open.add(group("no-bill", "t1", null));
    when(groups.findByShopIdAndStatus(SHOP, CafeTableGroupStatus.OPEN)).thenReturn(open);
    when(purchases.findAllById(any())).thenReturn(theirBills);

    assertEquals(
        Set.of("g-CREATED", "g-PENDING", "no-bill"),
        service.openGroups(SHOP, false).stream().map(g -> g.getId()).collect(Collectors.toSet()));
  }

  private static CafeTableGroup nameless(String id, String purchaseId) {
    CafeTableGroup g = group(id, "t1", purchaseId);
    g.setCustomerName(null);
    g.setCustomerPhone(null);
    return g;
  }

  @Test
  void aNamelessSessionIsListedUnderItsBillsCustomer() {
    Purchase b = storedBill("pa", PurchaseStatus.CREATED);
    b.setCafeTableGroupId("g1");
    b.setCustomerName("Ravi");
    when(groups.findByShopIdAndStatus(SHOP, CafeTableGroupStatus.OPEN))
        .thenReturn(List.of(nameless("g1", "pa")));
    when(purchases.findAllById(any())).thenReturn(List.of(b));

    assertEquals("Ravi", service.openGroups(SHOP, false).get(0).getCustomerName());
  }

  private void assertSessionTookTheGuest(String groupId) {
    ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> change = ArgumentCaptor.forClass(Update.class);
    verify(template, atLeastOnce()).updateFirst(which.capture(), change.capture(), eq(CafeTableGroup.class));
    assertEquals(groupId, which.getAllValues().get(0).getQueryObject().get("_id"));
    assertEquals(
        new Document("customerName", "Asha").append("customerPhone", "9876543210"),
        change.getAllValues().get(0).getUpdateObject().get("$set"));
    // A guest who joined since the session was read must not be renamed.
    Document blank = new Document("$in", Arrays.asList(null, ""));
    assertEquals(blank, which.getAllValues().get(0).getQueryObject().get("customerName"));
    assertEquals(blank, which.getAllValues().get(0).getQueryObject().get("customerPhone"));
  }

  @Test
  void aSessionThatAlreadyHasANameTakesOnlyThePhone() {
    order("o1", CafeTableOrderStatus.READY);
    CafeTableGroup named = nameless("g2", null);
    named.setCustomerName("Ravi");
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(named));

    service.move(SHOP, "o1", "g2");

    ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
    verify(template).updateFirst(which.capture(), any(Update.class), eq(CafeTableGroup.class));
    assertEquals(Set.of("_id", "customerPhone"), which.getValue().getQueryObject().keySet());
  }

  @Test
  void moveIntoANamelessSessionKeepsTheGuest() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(nameless("g2", null)));

    service.move(SHOP, "o1", "g2");

    assertEquals("g2", o.getGroupId());
    assertEquals("Asha", o.getCustomerName());
    assertEquals("9876543210", o.getCustomerPhone());
    assertSessionTookTheGuest("g2");
  }

  @Test
  void mergeIntoANamelessSessionKeepsTheGuest() {
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(nameless("g2", null)));
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(orders.findByGroupId("g1")).thenReturn(List.of(o));

    service.mergeGroups(SHOP, "g1", "g2");

    assertEquals("g2", o.getGroupId());
    assertEquals("Asha", o.getCustomerName());
    assertEquals("9876543210", o.getCustomerPhone());
    assertSessionTookTheGuest("g2");
  }

  private static Purchase bill(String id, String lineRef) {
    Purchase p = new Purchase();
    p.setId(id);
    p.setShopId(SHOP);
    p.setStatus(PurchaseStatus.CREATED);
    PurchaseItem i = item(null, 1);
    i.setLineRef(lineRef);
    p.setItems(new ArrayList<>(List.of(i)));
    return p;
  }

  @Test
  void closingASessionRejectsItsWaitingOrdersAndLeavesTheBillAlone() {
    CafeTableGroup g = group("g1", "t1", "pa");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));
    CafeTableOrder waiting = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder sent = order("o2", CafeTableOrderStatus.SENT);
    when(orders.findByGroupId("g1")).thenReturn(List.of(waiting, sent));
    service.closeGroup(SHOP, "u1", "g1");
    assertEquals(CafeTableOrderStatus.REJECTED, waiting.getStatus());
    assertEquals(CafeTableOrderStatus.SENT, sent.getStatus());
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
    verify(holds).release(SHOP, "lotA", "o1");
    verify(purchases, never()).save(any());
  }

  @Test
  void freeTableReleasesTheClaimAndRejectsAPaidWaitingOrderToo() {
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    CafeTableOrder paid = order("o1", CafeTableOrderStatus.READY);
    paid(paid, "231");
    OrderVoucher voucher = new OrderVoucher();
    voucher.setCode("TEA10");
    paid.setVoucher(voucher);
    when(orders.findByGroupId("g1")).thenReturn(List.of(paid));

    service.closeGroup(SHOP, "u1", "g1");

    assertEquals(CafeTableOrderStatus.REJECTED, paid.getStatus());
    assertEquals("Session closed", paid.getRejectReason());
    assertEquals("u1", paid.getRejectedBy());
    verify(vouchers).release("o1");
    verify(claim).release("t1", "g1");
  }

  @Test
  void freeTableEndsAPaidSessionWhoseFoodIsOut() {
    CafeTableGroup g = group("g1", "t1", null);
    g.setStatus(CafeTableGroupStatus.CLOSED);
    g.setClosedReason(CafeTableSessionEnd.SETTLED);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));
    when(orders.findByGroupId("g1")).thenReturn(List.of());

    service.closeGroup(SHOP, "u1", "g1");

    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq(CafeTableGroup.class));
    assertEquals("CASHIER", update.getValue().getUpdateObject().get("$set", Document.class).get("closedReason"));
    verify(claim).release("t1", "g1");
  }

  @Test
  void aSessionFreedByHandIsNotFreedAgain() {
    CafeTableGroup g = group("g1", "t1", null);
    g.setStatus(CafeTableGroupStatus.CLOSED);
    g.setClosedReason("CASHIER");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));

    assertThrows(ValidationException.class, () -> service.closeGroup(SHOP, "u1", "g1"));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
  }

  // ---- KOT

  private void stubClaim(CafeTableOrder claimed) {
    when(template.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class)))
        .thenReturn(claimed);
  }

  @Test
  void kotOnAnOrderThatIsNotReadyIsRefused() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    assertThrows(ValidationException.class, () -> service.kot(SHOP, "u1", "o1"));
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString(), any());
  }

  @Test
  void kotThatCannotRetakeItsStockStopsBeforeClaimingTheOrder() {
    order("o1", CafeTableOrderStatus.READY);
    doThrow(new BaseException(ErrorCode.INSUFFICIENT_STOCK, "Cake: sold out"))
        .when(orderService).claimAll(anyString(), anyString(), any(), any(), any());
    assertThrows(BaseException.class, () -> service.kot(SHOP, "u1", "o1"));
    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class));
  }

  @Test
  void kotClaimsMakesTheBillPutsLinesOnItOnceReleasesHoldsAndPunches() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder sent = new CafeTableOrder();
    sent.setId("o1");
    sent.setShopId(SHOP);
    sent.setTableId("t1");
    sent.setTableName("T1");
    sent.setGroupId("g1");
    sent.setStatus(CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.setItems(ready.getItems());
    stubClaim(sent);
    CafeTableGroup g = group("g1", "t1", null);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));
    Purchase made = new Purchase();
    made.setId("bill-1");
    made.setShopId(SHOP);
    made.setStatus(PurchaseStatus.CREATED);
    made.setItems(new ArrayList<>());
    when(mapper.toPurchaseForCart(any(), any(), any(), any(), any(), any(), anyString(), anyString(), any(), any())).thenReturn(made);
    when(purchases.save(any(Purchase.class))).thenAnswer(i -> i.getArgument(0));
    when(purchases.findById("bill-1")).thenReturn(Optional.of(made));
    when(tokens.allocateTokenForNewQuotation(anyString(), anyString())).thenReturn(Optional.of("12"));
    when(template.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableGroup.class)))
        .thenReturn(g);
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    when(kot.punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN)).thenReturn(List.of());

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("bill-1", out.getPurchaseId());
    assertEquals("12", made.getTokenNo());
    assertEquals("T1", made.getTableLabel());
    assertEquals("g1", made.getCafeTableGroupId());
    assertEquals("qr:o1:0", sent.getItems().get(0).getLineRef());
    verify(holds).release(SHOP, "lotA", "o1");
    verify(kot).punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN);
  }

  @Test
  void pressingKotAgainAfterItWasSentReusesThePunchAndDoesNotAddTheLinesTwice() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.getItems().get(0).setLineRef("qr:o1:0");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "bill-1")));
    Purchase bill = bill("bill-1", "qr:o1:0");
    when(purchases.findById("bill-1")).thenReturn(Optional.of(bill));
    when(kot.punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN)).thenReturn(List.of());
    service.kot(SHOP, "u1", "o1");
    // A repeat adds no lines but rewrites the totals, in case the first try died after the lines.
    verify(writer).writeCart(anyString(), any(), any());
    assertEquals(1, bill.getItems().size());
    verify(kot).punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN);
    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class));
  }

  @Test
  void aSettledBillStopsTheKotWithAClearMessage() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("p");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "bill-1")));
    Purchase done = bill("bill-1", "x");
    done.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("bill-1")).thenReturn(Optional.of(done));
    ValidationException e = assertThrows(ValidationException.class, () -> service.kot(SHOP, "u1", "o1"));
    assertTrue(e.getMessage().contains("settled"));
  }

  @Test
  void aKotRetriedAfterTheBillWasSettledWithItsLinesOnItJustFinishes() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("p");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "bill-1")));
    Purchase done = bill("bill-1", "qr:o1:0");
    done.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("bill-1")).thenReturn(Optional.of(done));

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("bill-1", out.getPurchaseId());
    verify(writer, never()).writeCart(anyString(), any(), any());
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString(), any());
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableOrder.class));
  }

  // ---- a paid order gets its own bill

  /** An order paid in full, claimed for the kitchen with its own bill id; returns the claimed order. */
  private CafeTableOrder paidAndClaimed() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    paid(ready, "231");
    CafeTableOrder sent = new CafeTableOrder();
    sent.setId("o1");
    sent.setShopId(SHOP);
    sent.setTableId("t1");
    sent.setTableName("T1");
    sent.setGroupId("g1");
    sent.setStatus(CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.setPaidInFull(true);
    sent.setOwnBillId("own-1");
    sent.setBillDue(true);
    sent.setItems(ready.getItems());
    sent.setPayments(ready.getPayments());
    stubClaim(sent);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "shared-1")));
    return sent;
  }

  private static void paid(CafeTableOrder o, String amount) {
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setMode("UPI");
    p.setAmount(new BigDecimal(amount));
    o.getPayments().add(p);
  }

  private Purchase ownBillIsMade() {
    Purchase made = new Purchase();
    made.setShopId(SHOP);
    made.setStatus(PurchaseStatus.CREATED);
    made.setItems(new ArrayList<>());
    when(mapper.toPurchaseForCart(any(), any(), any(), any(), any(), any(), anyString(), anyString(), any(), any())).thenReturn(made);
    when(purchases.findById("own-1")).thenReturn(Optional.empty(), Optional.of(made));
    when(purchases.insert(any(Purchase.class))).thenAnswer(i -> i.getArgument(0));
    when(tokens.allocateTokenForNewQuotation(anyString(), anyString())).thenReturn(Optional.of("12"));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    return made;
  }

  @Test
  void aPaidOrderIsBilledOnItsOwnAndCompletedInTheSamePress() {
    paidAndClaimed();
    Purchase made = ownBillIsMade();

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("own-1", out.getPurchaseId());
    assertEquals("own-1", made.getId());
    assertEquals("o1", made.getCafeTableOrderId());
    assertEquals("g1", made.getCafeTableGroupId());
    assertEquals(null, out.getBillError());
    ArgumentCaptor<UpdatePurchaseStatusRequest> done = ArgumentCaptor.forClass(UpdatePurchaseStatusRequest.class);
    verify(checkout, times(2)).settle(eq(SHOP), eq("u1"), done.capture());
    // a new bill cannot be completed straight away: it is held first, as on the Sell screen
    assertEquals(
        List.of(PurchaseStatus.PENDING, PurchaseStatus.COMPLETED),
        done.getAllValues().stream().map(UpdatePurchaseStatusRequest::getStatus).toList());
    assertEquals("own-1", done.getValue().getPurchaseId());
    assertEquals("ONLINE", done.getValue().getPaymentMethod());
    // the table's shared bill is not touched, and the group does not point at this one
    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableGroup.class));
  }

  @Test
  void aBillThatFailsStillSendsTheKitchenTicketAndAsksForARetry() {
    paidAndClaimed();
    ownBillIsMade();
    when(kot.punch(SHOP, "u1", "own-1", "qr-punch-1", CafeOrderType.DINE_IN))
        .thenReturn(List.of(CafeKotTicket.builder().kotId("k1").build()));
    doThrow(new ValidationException("Your plan has no bills left"))
        .when(checkout).settle(anyString(), anyString(), any());

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("k1", out.getTickets().get(0).getKotId());
    assertEquals("Your plan has no bills left", out.getBillError());
    assertTrue(out.getOrder().isKotPending(), "older screens offer Retry on this");
  }

  @Test
  void aRetryAfterTheBillWasCompletedOnlyReturnsTheTickets() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.setOwnBillId("own-1");
    sent.setPaidInFull(true);
    sent.setBillDue(true);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    Purchase done = bill("own-1", "qr:o1:0");
    done.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("own-1")).thenReturn(Optional.of(done));
    when(kot.listKots(SHOP, "own-1")).thenReturn(List.of(CafeKotTicket.builder().kotId("k1").build()));

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("k1", out.getTickets().get(0).getKotId());
    verify(checkout, never()).settle(anyString(), anyString(), any());
    verify(writer, never()).writeCart(anyString(), any(), any());
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString(), any());
  }

  @Test
  void moneyOwedToTheGuestIsHandedBackBeforeTheOrderIsBilled() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    paid(ready, "300");

    ValidationException e = assertThrows(ValidationException.class, () -> service.kot(SHOP, "u1", "o1"));

    assertTrue(e.getMessage().contains("69.00"), e.getMessage());
    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class));
  }

  @Test
  void aPlanThatCannotTakeTheBillStopsThePressBeforeTheKitchenHearsOfIt() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    paid(ready, "231");
    doThrow(new ValidationException("Your plan has no bills left")).when(checkout).assertCanBill(eq(SHOP), any());

    assertThrows(ValidationException.class, () -> service.kot(SHOP, "u1", "o1"));

    verify(template, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class));
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString(), any());
  }

  @Test
  void moneyIsNotHandedBackFromABilledOrder() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    paid(sent, "231");
    sent.setPurchaseId("own-1");
    Purchase done = bill("own-1", "qr:o1:0");
    done.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("own-1")).thenReturn(Optional.of(done));

    ValidationException e =
        assertThrows(ValidationException.class, () -> service.addRefund(SHOP, "u1", "o1", pay("UPI", "231")));

    assertTrue(e.getMessage().contains("Return"), e.getMessage());
  }

  @Test
  void aPaymentMarksTheOrderPaidInFullOnlyWhenItCoversTheAmount() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    service.addPayment(SHOP, "u1", "o1", pay("CASH", "100"));
    assertEquals(false, o.isPaidInFull());
    service.addPayment(SHOP, "u1", "o1", pay("UPI", "131"));
    assertEquals(true, o.isPaidInFull());
  }

  // ---- cooking and delivered

  @Test
  void sentOrdersAreCookingUntilMarkedDelivered() {
    CafeTableOrder cooking = order("o1", CafeTableOrderStatus.SENT);
    cooking.setPurchaseId("own-1");
    CafeTableOrder delivered = order("o2", CafeTableOrderStatus.SENT);
    delivered.setPurchaseId("own-2");
    delivered.setDeliveredAt(Instant.now());
    CafeTableOrder stuck = order("o3", CafeTableOrderStatus.SENT); // its KOT did not finish: still on the queue
    CafeTableOrder unbilled = order("o4", CafeTableOrderStatus.SENT); // its bill failed: also still on the queue
    unbilled.setPurchaseId("own-4");
    unbilled.setBillDue(true);
    when(orders.findByShopIdAndStatusAndCreatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.SENT), any()))
        .thenReturn(List.of(cooking, delivered, stuck, unbilled));
    Purchase done = bill("own-1", "x");
    done.setStatus(PurchaseStatus.COMPLETED);
    done.setInvoiceNo("INV-7");
    when(template.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(done));

    CafeQrKitchenResponse kitchen = service.kitchen(SHOP);

    assertEquals(List.of("o1"), kitchen.getCooking().stream().map(CafeQrCashierOrderResponse::getId).toList());
    assertEquals(List.of("o2"), kitchen.getDelivered().stream().map(CafeQrCashierOrderResponse::getId).toList());
    assertTrue(kitchen.getCooking().get(0).isBilled());
    assertEquals("INV-7", kitchen.getCooking().get(0).getInvoiceNo());
    assertEquals(false, kitchen.getDelivered().get(0).isBilled());
    assertNull(kitchen.getDelivered().get(0).getInvoiceNo());
    ArgumentCaptor<Query> read = ArgumentCaptor.forClass(Query.class);
    verify(template).find(read.capture(), eq(Purchase.class));
    assertEquals(Set.of("_id", "invoiceNo"), read.getValue().getFieldsObject().keySet(), "not the whole bills");
  }

  @Test
  void aCounterOrderWithoutANameIsAGuestForOlderScreens() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.SENT);
    o.setCounter(true);
    o.setCustomerName(null);

    assertEquals("Guest", service.delivered(SHOP, "o1", true).getCustomerName());
  }

  @Test
  void onlyASentOrderCanBeMarkedDelivered() {
    order("o1", CafeTableOrderStatus.READY);
    assertThrows(ValidationException.class, () -> service.delivered(SHOP, "o1", true));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(CafeTableOrder.class));
  }

  @Test
  void deliveredCanBeUndone() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.SENT);
    o.setDeliveredAt(Instant.now());

    CafeQrCashierOrderResponse r = service.delivered(SHOP, "o1", false);

    assertEquals(null, r.getDeliveredAt());
  }

  // ---- a paid order whose bill failed

  private CafeTableOrder billFailed(PurchaseStatus billStatus) {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.SENT);
    o.setOwnBillId("own-1");
    o.setPurchaseId("own-1");
    o.setBillDue(true);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setMode("CASH");
    p.setAmount(new BigDecimal("231"));
    o.getPayments().add(p);
    Purchase own = bill("own-1", "qr:o1:0");
    own.setStatus(billStatus);
    when(purchases.findById("own-1")).thenReturn(Optional.of(own));
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    return o;
  }

  @Test
  void noMoneyGoesBackWhileTheOrderCanStillBeBilled() {
    billFailed(PurchaseStatus.PENDING);
    CafeQrPaymentRequest back = new CafeQrPaymentRequest();
    back.setMode("CASH");
    back.setAmount(new BigDecimal("231"));

    ValidationException e =
        assertThrows(ValidationException.class, () -> service.addRefund(SHOP, "u1", "o1", back));

    assertTrue(e.getMessage().contains("Reject the order"), e.getMessage());
    verify(orders, never()).save(any(CafeTableOrder.class));
  }

  @Test
  void anOrderWhoseBillFailedCanBeRejectedAndItsUnfinishedBillGoes() {
    billFailed(PurchaseStatus.PENDING);
    CafeTableOrder rejected = new CafeTableOrder();
    rejected.setId("o1");
    rejected.setShopId(SHOP);
    rejected.setGroupId("g1");
    rejected.setStatus(CafeTableOrderStatus.REJECTED);
    rejected.setItems(new ArrayList<>(List.of(item("inventory:lotA", 1))));
    stubClaim(rejected);
    when(template.remove(any(Query.class), eq(Purchase.class))).thenReturn(DeleteResult.acknowledged(1));

    CafeQrCashierOrderResponse r = service.reject(SHOP, "u1", "o1", "no bills left");

    assertEquals(CafeTableOrderStatus.REJECTED, r.getStatus());
    ArgumentCaptor<Query> removed = ArgumentCaptor.forClass(Query.class);
    verify(template).remove(removed.capture(), eq(Purchase.class));
    assertTrue(removed.getValue().getQueryObject().toString().contains("$ne"), "never a completed bill");
    verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void anOrderWhoseBillGotCompletedMeanwhileIsNotRejected() {
    billFailed(PurchaseStatus.PENDING);
    when(template.remove(any(Query.class), eq(Purchase.class))).thenReturn(DeleteResult.acknowledged(0));

    BaseException e = assertThrows(BaseException.class, () -> service.reject(SHOP, "u1", "o1", null));

    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, e.getErrorCode());
    verify(holds, never()).release(anyString(), anyString(), anyString());
  }

  @Test
  void anOrderOnACompletedBillIsNotRejected() {
    billFailed(PurchaseStatus.COMPLETED);
    assertThrows(ValidationException.class, () -> service.reject(SHOP, "u1", "o1", null));
    verify(template, never()).remove(any(Query.class), eq(Purchase.class));
  }

  // ---- queue

  @Test
  void theQueueShowsOpenOrdersAndTodaysRejectedOnesThatOweMoneyWithTheCustomerBadge() {
    CafeTableOrder open = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder owed = order("o2", CafeTableOrderStatus.REJECTED);
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("50"));
    owed.getPayments().add(p);
    CafeTableOrder cleared = order("o3", CafeTableOrderStatus.REJECTED);
    when(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(eq(SHOP), any())).thenReturn(List.of(open));
    when(orders.findByShopIdAndStatusAndUpdatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.REJECTED), any()))
        .thenReturn(List.of(owed, cleared));
    when(customers.findByPhones(eq(SHOP), any())).thenReturn(Map.of("9876543210", new CustomerDirectory.Match("c1", "Asha Rao")));
    List<CafeQrCashierOrderResponse> q = service.queue(SHOP);
    assertEquals(List.of("o1", "o2"), q.stream().map(CafeQrCashierOrderResponse::getId).toList());
    assertEquals("Asha Rao", q.get(0).getExistingCustomerName());
    // One batch lookup for the whole queue, never one per phone.
    verify(customers, times(1)).findByPhones(eq(SHOP), any());
    verify(customers, never()).findByPhone(anyString(), anyString());
    assertNotNull(q.get(0).getHoldState());
    assertEquals("expired", q.get(0).getHoldState(), "no live hold for lotA");
  }

  @Test
  void cashierQueueLineHasExtras() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    ready.getItems().get(0).setExtras(
        List.of(new PurchaseItem.Extra("top", "Toppings", "paneer", "Paneer", new BigDecimal("40"))));
    when(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(eq(SHOP), any())).thenReturn(List.of(ready));

    List<CafeQrCashierOrderResponse> q = service.queue(SHOP);

    CafeQrCashierOrderResponse.Extra extra = q.get(0).getLines().get(0).getExtras().get(0);
    assertEquals("Paneer", extra.getName());
    assertEquals(0, new BigDecimal("40").compareTo(extra.getPrice()));
  }

  @Test
  void aMissingShopIsRefused() {
    assertThrows(com.inventory.common.exception.AuthenticationException.class, () -> service.queue(null));
  }

  // ---- KOT that stops part way, prepaid, edit order, merge retry, groups list

  private CafeTableOrder stalledKot(String id) {
    CafeTableOrder o = order(id, CafeTableOrderStatus.SENT);
    o.setPunchId("punch-1");
    o.setUpdatedAt(Instant.now().minusSeconds(120));
    return o;
  }

  @Test
  void anOrderWhoseKotStoppedPartWayStaysInTheQueueFlaggedForRetry() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    ready.getItems().get(0).setTotalAmount(new BigDecimal("100.00"));
    CafeTableOrder stuck = stalledKot("o2");
    when(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(eq(SHOP), any())).thenReturn(List.of(ready));
    when(orders.findByShopIdAndStatusAndPurchaseIdIsNullAndCreatedAtAfter(eq(SHOP), eq(CafeTableOrderStatus.SENT), any()))
        .thenReturn(List.of(stuck));
    List<CafeQrCashierOrderResponse> q = service.queue(SHOP);
    assertEquals(2, q.size());
    assertEquals(false, q.get(0).isKotPending());
    assertEquals(true, q.get(1).isKotPending());
    assertEquals(0, new BigDecimal("100.00").compareTo(q.get(0).getLines().get(0).getLineTotal()), "server-computed line total");
  }

  @Test
  void rejectingAStalledKotTakesItsLinesOffTheBillAndReleasesTheStock() {
    stalledKot("o1");
    CafeTableGroup g = group("g1", "t1", "bill-1");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));
    Purchase bill = bill("bill-1", "qr:o1:0");
    bill.getItems().add(billLine("other"));
    when(purchases.findById("bill-1")).thenReturn(Optional.of(bill));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    CafeTableOrder rejected = new CafeTableOrder();
    rejected.setId("o1");
    rejected.setShopId(SHOP);
    rejected.setGroupId("g1");
    rejected.setStatus(CafeTableOrderStatus.REJECTED);
    rejected.setItems(new ArrayList<>(List.of(item("inventory:lotA", 1))));
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setAmount(new BigDecimal("231"));
    rejected.getPayments().add(p);
    stubClaim(rejected);

    CafeQrCashierOrderResponse r = service.reject(SHOP, "u1", "o1", "printer died");

    assertEquals(CafeTableOrderStatus.REJECTED, r.getStatus());
    assertEquals(0, new BigDecimal("-231").compareTo(r.getBalance()), "the prepaid money shows as return 231");
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<PurchaseItem>> kept = ArgumentCaptor.forClass(List.class);
    verify(checkout).applyCartTotals(any(), kept.capture(), any());
    assertEquals(List.of("other"), kept.getValue().stream().map(PurchaseItem::getLineRef).toList());
    verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void aKotStillRunningCannotBeRejectedFromUnderneath() {
    stalledKot("o1");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    stubClaim(null);
    BaseException e = assertThrows(BaseException.class, () -> service.reject(SHOP, "u1", "o1", null));
    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, e.getErrorCode());
    verify(holds, never()).release(anyString(), anyString(), anyString());
  }

  @Test
  void aRunningPressKeepsItsBillWhenARejectIsRefused() {
    stalledKot("o1").setOwnBillId("own-1");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    when(purchases.findById("own-1")).thenReturn(Optional.of(bill("own-1", "qr:o1:0")));
    stubClaim(null);

    assertThrows(BaseException.class, () -> service.reject(SHOP, "u1", "o1", null));

    verify(template, never()).remove(any(Query.class), eq(Purchase.class));
  }

  @Test
  void anOrderWhoseOwnBillWasCancelledInSellCanStillBeRejected() {
    billFailed(PurchaseStatus.CANCELLED);
    CafeTableOrder rejected = new CafeTableOrder();
    rejected.setId("o1");
    rejected.setShopId(SHOP);
    rejected.setGroupId("g1");
    rejected.setStatus(CafeTableOrderStatus.REJECTED);
    rejected.setItems(new ArrayList<>(List.of(item("inventory:lotA", 1))));
    stubClaim(rejected);

    CafeQrCashierOrderResponse r = service.reject(SHOP, "u1", "o1", null);

    assertEquals(CafeTableOrderStatus.REJECTED, r.getStatus());
    // The cancelled bill stays as the record of what happened in Sell.
    verify(template, never()).remove(any(Query.class), eq(Purchase.class));
  }

  private static PurchaseItem billLine(String ref) {
    PurchaseItem i = item(null, 1);
    i.setLineRef(ref);
    return i;
  }

  @Test
  void aKotThatFailsAfterTheClaimIsRetriedWithoutDoubleLinesOrADoublePunch() {
    CafeTableOrder ready = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder sent = new CafeTableOrder();
    sent.setId("o1");
    sent.setShopId(SHOP);
    sent.setTableId("t1");
    sent.setTableName("T1");
    sent.setGroupId("g1");
    sent.setStatus(CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.setItems(ready.getItems());
    stubClaim(sent);
    CafeTableGroup g = group("g1", "t1", "bill-1");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(g));
    Purchase bill = bill("bill-1", "x");
    bill.setItems(new ArrayList<>());
    when(purchases.findById("bill-1")).thenReturn(Optional.of(bill));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    when(kot.punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN)).thenThrow(new IllegalStateException("printer")).thenReturn(List.of());

    assertThrows(IllegalStateException.class, () -> service.kot(SHOP, "u1", "o1"));
    // Claimed, lines on the bill, no bill id on the order: the queue offers Retry KOT.
    assertEquals(1, bill.getItems().size());
    assertEquals(true, CafeQrCashierService.isKotPending(sent));

    when(orders.findByIdAndShopId("o1", SHOP)).thenReturn(Optional.of(sent));
    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals(1, bill.getItems().size(), "lines added once");
    assertEquals("bill-1", out.getPurchaseId());
    verify(kot, times(2)).punch(SHOP, "u1", "bill-1", "qr-punch-1", CafeOrderType.DINE_IN);
  }

  @Test
  void kotOnAnExpiredHoldWhoseStockWasSoldChangesNothing() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", null)));
    doThrow(new BaseException(ErrorCode.INSUFFICIENT_STOCK, "Cake: sold out"))
        .when(orderService).claimAll(anyString(), anyString(), any(), any(), any());
    BaseException e = assertThrows(BaseException.class, () -> service.kot(SHOP, "u1", "o1"));
    assertEquals(ErrorCode.INSUFFICIENT_STOCK, e.getErrorCode());
    assertEquals(CafeTableOrderStatus.READY, o.getStatus());
    verify(purchases, never()).save(any());
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString(), any());
  }

  @Test
  void anEditThatFailsToSaveStillHoldsWhatTheOrderHadSoNothingIsSoldFromUnderIt() {
    order("o1", CafeTableOrderStatus.READY);
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item("inventory:lotB", 1)));
    when(orders.save(any(CafeTableOrder.class))).thenThrow(new org.springframework.dao.OptimisticLockingFailureException("stale"));
    assertThrows(BaseException.class, () -> service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest()));
    // The new lot was taken first and the old one never released; nothing was trimmed after the failed save.
    verify(orderService).claimAll(eq(SHOP), eq("o1"), eq(Map.of("lotA", 1, "lotB", 1)), any(), any(Instant.class));
    verify(holds, never()).release(anyString(), anyString(), anyString());
  }

  @Test
  void anEditTrimsTheHoldsOnlyAfterTheOrderIsSaved() {
    order("o1", CafeTableOrderStatus.READY);
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item("inventory:lotB", 1)));
    service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest());
    var order = inOrder(orderService, orders, holds);
    order.verify(orderService).claimAll(eq(SHOP), eq("o1"), eq(Map.of("lotA", 1, "lotB", 1)), any(), any(Instant.class));
    order.verify(orders).save(any(CafeTableOrder.class));
    order.verify(orderService).claimAll(eq(SHOP), eq("o1"), eq(Map.of("lotB", 1)), any(), any(Instant.class));
    order.verify(holds).release(SHOP, "lotA", "o1");
  }

  @Test
  void aMergeThatStoppedAfterCancellingTheSourceBillIsFinishedByPressingMergeAgain() {
    CafeTableGroup src = group("g1", "t1", "pa");
    CafeTableGroup dst = group("g2", "t1", "pb");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(src));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(dst));
    when(groups.findById("g2")).thenReturn(Optional.of(dst));
    Purchase a = bill("pa", "qr:o1:0");
    a.setStatus(PurchaseStatus.CANCELLED);
    when(purchases.findById("pa")).thenReturn(Optional.of(a));
    when(purchases.findById("pb")).thenReturn(Optional.of(bill("pb", "qr:o1:0")));
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(orders.findByGroupId("g1")).thenReturn(List.of(o));
    service.mergeGroups(SHOP, "g1", "g2");
    assertEquals("g2", o.getGroupId());
    verify(writer, never()).writeCart(anyString(), any(), any());
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
  }

  @Test
  void aMergeCancelsTheSourceBillOnlyAfterTheLinesAndOrdersHaveMoved() {
    CafeTableGroup src = group("g1", "t1", "pa");
    CafeTableGroup dst = group("g2", "t1", "pb");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(src));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.of(dst));
    when(groups.findById("g2")).thenReturn(Optional.of(dst));
    Purchase a = bill("pa", null);
    a.getItems().get(0).setLineRef(null);
    Purchase b = bill("pb", "qr:o2:0");
    when(purchases.findById("pa")).thenReturn(Optional.of(a));
    when(purchases.findById("pb")).thenReturn(Optional.of(b));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    when(writer.cancelIfUnchanged(eq(SHOP), any())).thenReturn(true);
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    when(orders.findByGroupId("g1")).thenReturn(List.of(o));
    service.mergeGroups(SHOP, "g1", "g2");
    var seq = inOrder(writer, orders, template);
    seq.verify(writer).writeCart(eq(SHOP), any(), any());
    seq.verify(orders).save(o);
    seq.verify(writer).cancelIfUnchanged(SHOP, a);
    seq.verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
    assertEquals("mv:pa:" + a.getItems().get(0).getSellableRef() + ":1", b.getItems().get(1).getLineRef(), "a line with no ref gets a fixed one, so a repeat cannot add it twice");
  }

  @Test
  void theGroupListCarriesPrepaidAndBalanceDueAndCanListPrepaidBillsNotYetSettled() {
    CafeTableGroup open = group("g1", "t1", "pa");
    open.setCreatedAt(Instant.parse("2026-12-29T14:12:00Z"));
    CafeTableGroup closed = group("g2", "t1", "pb");
    closed.setStatus(CafeTableGroupStatus.CLOSED);
    Purchase a = bill("pa", "x");
    a.setGrandTotal(new BigDecimal("105"));
    a.setCafeTableGroupId("g1");
    Purchase b = bill("pb", "y");
    b.setGrandTotal(new BigDecimal("60"));
    b.setCafeTableGroupId("g2");
    CafeTableOrder o1 = order("o1", CafeTableOrderStatus.SENT);
    o1.setGroupId("g1");
    CafeTableOrder.Payment p = new CafeTableOrder.Payment();
    p.setMode("UPI");
    p.setAmount(new BigDecimal("104.80"));
    o1.getPayments().add(p);
    CafeTableOrder o2 = order("o2", CafeTableOrderStatus.SENT);
    o2.setGroupId("g2");
    when(groups.findByShopIdAndStatus(SHOP, CafeTableGroupStatus.OPEN)).thenReturn(List.of(open));
    when(purchases.findAllById(any())).thenReturn(List.of(a));
    when(orders.findByGroupIdIn(any())).thenReturn(List.of(o1, o2));
    var list = service.openGroups(SHOP, false);
    assertEquals(0, new BigDecimal("104.80").compareTo(list.get(0).getPrepaidAmount()));
    assertEquals(0, new BigDecimal("0.20").compareTo(list.get(0).getBalanceDue()));
    assertEquals(0, new BigDecimal("105").compareTo(list.get(0).getBillTotal()));
    assertEquals(open.getCreatedAt(), list.get(0).getOpenedAt());

    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, PurchaseStatus.CREATED)).thenReturn(List.of(a, b));
    when(groups.findAllById(any())).thenReturn(List.of(open, closed));
    var unsettled = service.openGroups(SHOP, true);
    assertEquals(List.of("g1"), unsettled.stream().map(g -> g.getId()).toList(), "g2 prepaid nothing");
  }

  // ---- split payments, customer paid, how it was paid

  private static CafeQrPaymentRequest split(String cash, String otherMode, String other) {
    CafeQrPaymentRequest r = new CafeQrPaymentRequest();
    CafeQrPaymentRequest.Leg c = new CafeQrPaymentRequest.Leg();
    c.setMode("CASH");
    c.setAmount(new BigDecimal(cash));
    CafeQrPaymentRequest.Leg o = new CafeQrPaymentRequest.Leg();
    o.setMode(otherMode);
    o.setAmount(new BigDecimal(other));
    r.setLegs(List.of(c, o));
    return r;
  }

  @Test
  void aCashPlusOnlinePaymentIsOneRequestAndOneSave() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);

    CafeQrCashierOrderResponse r = service.addPayment(SHOP, "u1", "o1", split("100", "UPI", "131"));

    assertEquals(CafeTableOrderStatus.READY, r.getStatus());
    assertEquals(0, new BigDecimal("231").compareTo(r.getPaid()));
    assertEquals(List.of("CASH", "UPI"), r.getPaidBreakdown().stream().map(p -> p.getMode()).toList());
    // How and when, for the Phone orders view (cafe-dine-in-ux G5): the legs of one payment share a time.
    assertNotNull(r.getLastPaidAt());
    assertTrue(List.of("CASH", "UPI").contains(r.getLastPaymentMode()));
    verify(orders, times(1)).save(any(CafeTableOrder.class));
  }

  @Test
  void aBadLegSavesNothing() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);

    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", split("100", "BITCOIN", "131")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", split("100", "CASH", "131")));

    assertEquals(0, o.getPayments().size());
    verify(orders, never()).save(any(CafeTableOrder.class));
  }

  @Test
  void cashAboveWhatIsDueIsRefusedAndCustomerPaidCarriesTheRest() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", pay("CASH", "300")));

    CafeQrPaymentRequest req = pay("CASH", "231");
    req.setCashReceived(new BigDecimal("500"));
    service.addPayment(SHOP, "u1", "o1", req);

    CafeTableOrder.Payment saved = o.getPayments().get(0);
    assertEquals(0, new BigDecimal("231.00").compareTo(saved.getAmount()), "paid is what the order took");
    assertEquals(0, new BigDecimal("500.00").compareTo(saved.getCashReceived()));
    assertEquals(0, new BigDecimal("269.00").compareTo(saved.getChangeReturned()));
  }

  @Test
  void theCashLegIsLimitedToWhatIsDueMinusTheOnlineLeg() {
    // 231 due: Cash 200 + UPI 231 would record 431 paid, so the cash limit is 0.
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", split("200", "UPI", "231")));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", split("132", "UPI", "100")));
    service.addPayment(SHOP, "u1", "o1", split("131", "UPI", "100"));
  }

  @Test
  void onlineOverpayIsStillRecordedAndShowsAsReturn() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);

    CafeQrCashierOrderResponse r = service.addPayment(SHOP, "u1", "o1", pay("UPI", "300"));

    assertEquals(0, new BigDecimal("300").compareTo(r.getPaid()));
    assertEquals(0, new BigDecimal("-69").compareTo(r.getBalance()), "return 69");
  }

  @Test
  void customerPaidOnAnOnlineOnlyPaymentIsRefused() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    CafeQrPaymentRequest req = pay("UPI", "231");
    req.setCashReceived(new BigDecimal("500"));
    assertThrows(ValidationException.class, () -> service.addPayment(SHOP, "u1", "o1", req));
  }

  @Test
  void thePaidBreakdownNeverGoesNegativeAndSumsToPaid() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    CafeTableOrder.Payment upi = new CafeTableOrder.Payment();
    upi.setMode("UPI");
    upi.setAmount(new BigDecimal("260"));
    o.getPayments().add(upi);
    CafeTableOrder.Refund cash = new CafeTableOrder.Refund();
    cash.setMode("CASH");
    cash.setAmount(new BigDecimal("60"));
    o.getRefunds().add(cash);

    var parts = CafeQrCashierService.paidBreakdown(o);

    assertEquals(1, parts.size());
    assertEquals("UPI", parts.get(0).getMode());
    assertEquals(0, new BigDecimal("200").compareTo(parts.get(0).getAmount()));
  }

  @Test
  void theOldSingleModeRequestStillWorks() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    CafeQrCashierOrderResponse r = service.addPayment(SHOP, "u1", "o1", pay("CARD", "231"));
    assertEquals(CafeTableOrderStatus.READY, r.getStatus());
    assertEquals("CARD", r.getPaidBreakdown().get(0).getMode());
    assertEquals("CARD", r.getLastPaymentMode());
  }

  // ---- order type

  @Test
  void anEditKeepsATakeAwayOrderTakeAway() {
    CafeTableOrder o = order("o1", CafeTableOrderStatus.READY);
    o.setOrderType(CafeOrderType.TAKE_AWAY);
    when(orderService.price(eq(SHOP), any())).thenReturn(List.of(item(null, 1)));

    CafeQrCashierOrderResponse r =
        service.edit(SHOP, "o1", new com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest());

    assertEquals(CafeOrderType.TAKE_AWAY, o.getOrderType());
    assertEquals(CafeOrderType.TAKE_AWAY, r.getOrderType());
  }

  @Test
  void anOrderFromBeforeOrderTypesIsDineInOnItsBillLinesAndInTheQueue() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "bill-1")));
    Purchase bill = bill("bill-1", "qr:other:0");
    when(purchases.findById("bill-1")).thenReturn(Optional.of(bill));
    when(writer.writeCart(eq(SHOP), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals(CafeOrderType.DINE_IN, sent.getItems().get(0).getOrderType());
    assertEquals(CafeOrderType.DINE_IN, out.getOrder().getOrderType());
  }
}
