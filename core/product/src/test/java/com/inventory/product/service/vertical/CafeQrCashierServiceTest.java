package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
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
import com.inventory.product.rest.dto.request.CafeQrPaymentRequest;
import com.inventory.product.rest.dto.response.CafeQrCashierOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrKotResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    service =
        new CafeQrCashierService(
            orders, groups, mock(CafeTableRepository.class), settingsRepo, purchases, writer, mapper, template,
            holds, orderService, checkout, tokens, customers, kot);
    settings = new CafeQrSettings();
    settings.setPaymentTiming(CafePaymentTiming.PAY_FIRST);
    when(settingsRepo.findById(SHOP)).thenReturn(Optional.of(settings));
    when(orderService.amountOf(any())).thenAnswer(i -> orderAmount);
    when(orders.save(any(CafeTableOrder.class))).thenAnswer(i -> i.getArgument(0));
    when(customers.findByPhone(anyString(), anyString())).thenReturn(Optional.empty());
    when(holds.liveOrderIdsByLot(anyString(), any())).thenReturn(Map.of());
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
    when(groups.findById("g2")).thenReturn(Optional.of(dst));
    when(orders.findByGroupId("g1")).thenReturn(List.of());
    service.mergeGroups(SHOP, "g1", "g2");
    assertEquals(2, b.getItems().size());
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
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

  // ---- KOT

  private void stubClaim(CafeTableOrder claimed) {
    when(template.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableOrder.class)))
        .thenReturn(claimed);
  }

  @Test
  void kotOnAnOrderThatIsNotReadyIsRefused() {
    order("o1", CafeTableOrderStatus.AWAITING_PAYMENT);
    assertThrows(ValidationException.class, () -> service.kot(SHOP, "u1", "o1"));
    verify(kot, never()).punch(anyString(), anyString(), anyString(), anyString());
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
    when(kot.punch(SHOP, "u1", "bill-1", "qr-punch-1")).thenReturn(List.of());

    CafeQrKotResponse out = service.kot(SHOP, "u1", "o1");

    assertEquals("bill-1", out.getPurchaseId());
    assertEquals("12", made.getTokenNo());
    assertEquals("T1", made.getTableLabel());
    assertEquals("g1", made.getCafeTableGroupId());
    assertEquals("qr:o1:0", sent.getItems().get(0).getLineRef());
    verify(holds).release(SHOP, "lotA", "o1");
    verify(kot).punch(SHOP, "u1", "bill-1", "qr-punch-1");
  }

  @Test
  void pressingKotAgainAfterItWasSentReusesThePunchAndDoesNotAddTheLinesTwice() {
    CafeTableOrder sent = order("o1", CafeTableOrderStatus.SENT);
    sent.setPunchId("punch-1");
    sent.getItems().get(0).setLineRef("qr:o1:0");
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group("g1", "t1", "bill-1")));
    Purchase bill = bill("bill-1", "qr:o1:0");
    when(purchases.findById("bill-1")).thenReturn(Optional.of(bill));
    when(kot.punch(SHOP, "u1", "bill-1", "qr-punch-1")).thenReturn(List.of());
    service.kot(SHOP, "u1", "o1");
    // A repeat adds no lines but rewrites the totals, in case the first try died after the lines.
    verify(writer).writeCart(anyString(), any(), any());
    assertEquals(1, bill.getItems().size());
    verify(kot).punch(SHOP, "u1", "bill-1", "qr-punch-1");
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
    when(customers.findByPhone(SHOP, "9876543210")).thenReturn(Optional.of(new CustomerDirectory.Match("c1", "Asha Rao")));
    List<CafeQrCashierOrderResponse> q = service.queue(SHOP);
    assertEquals(List.of("o1", "o2"), q.stream().map(CafeQrCashierOrderResponse::getId).toList());
    assertEquals("Asha Rao", q.get(0).getExistingCustomerName());
    assertNotNull(q.get(0).getHoldState());
    assertEquals("expired", q.get(0).getHoldState(), "no live hold for lotA");
  }

  @Test
  void aMissingShopIsRefused() {
    assertThrows(com.inventory.common.exception.AuthenticationException.class, () -> service.queue(null));
  }
}
