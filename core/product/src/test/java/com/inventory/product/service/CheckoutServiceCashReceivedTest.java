package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.times;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.service.UsageService;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.rest.dto.response.CheckoutResponse;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.service.vertical.CafeStockHoldService;
import com.inventory.product.service.vertical.CafeTableClaim;
import com.inventory.product.service.vertical.CafeTablePrepaid;
import com.inventory.product.service.vertical.CafeTableSessionEnd;
import com.inventory.product.service.vertical.CheckoutCompletionOrchestrator;
import com.inventory.product.validation.CheckoutValidator;
import com.inventory.shopvoucher.api.ShopVouchers;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Customer Paid and Amount Refund on checkout completion: recorded on the bill when the cashier
 * entered what was handed over, validated before an invoice number is drawn, and measured against
 * the cash the counter takes (a QR table's prepaid cash is not counted).
 */
class CheckoutServiceCashReceivedTest {

  private static final String SHOP_ID = "shop-1";
  private static final String USER_ID = "user-1";
  private static final String BILL_ID = "bill-7";

  private InMemoryPurchases purchases;
  private InvoiceSequenceService sequence;
  private CheckoutService checkoutService;
  private UsageService usageService;
  private CheckoutCompletionOrchestrator orchestrator;
  private com.inventory.product.domain.repository.InventoryRepository inventoryRepository;
  private org.springframework.data.mongodb.core.MongoTemplate inventoryTemplate;

  @BeforeEach
  void setUp() {
    purchases = new InMemoryPurchases();
    checkoutService = new CheckoutService();
    usageService = mock(UsageService.class);
    orchestrator = mock(CheckoutCompletionOrchestrator.class);
    when(orchestrator.onPurchaseCompleted(any(Purchase.class))).thenReturn(Optional.empty());

    PurchaseMapper purchaseMapper = mock(PurchaseMapper.class);
    when(purchaseMapper.toCheckoutResponse(any(Purchase.class))).thenReturn(new CheckoutResponse());

    InvoiceSequenceService invoiceSequenceService = mock(InvoiceSequenceService.class);
    sequence = invoiceSequenceService;
    when(invoiceSequenceService.getNextInvoiceNo(anyString())).thenReturn("INV-0001");

    ReflectionTestUtils.setField(checkoutService, "purchaseRepository", purchases.repository());
    ReflectionTestUtils.setField(checkoutService, "purchaseMapper", purchaseMapper);
    ReflectionTestUtils.setField(checkoutService, "checkoutValidator", new CheckoutValidator());
    ReflectionTestUtils.setField(checkoutService, "usageService", usageService);
    ReflectionTestUtils.setField(
        checkoutService, "invoiceSequenceService", invoiceSequenceService);
    ReflectionTestUtils.setField(checkoutService, "checkoutCompletionOrchestrator", orchestrator);
    // main's estimate guard on the settle path; a plain sale passes it.
    ReflectionTestUtils.setField(
        checkoutService,
        "estimateInventoryPolicy",
        mock(com.inventory.product.service.estimate.EstimateInventoryPolicy.class));
    ReflectionTestUtils.setField(
        checkoutService,
        "purchaseTargetedWriter",
        new PurchaseTargetedWriter(purchases.mongoTemplate()));
    inventoryRepository = mock(com.inventory.product.domain.repository.InventoryRepository.class);
    inventoryTemplate = mock(org.springframework.data.mongodb.core.MongoTemplate.class);
    ReflectionTestUtils.setField(checkoutService, "inventoryRepository", inventoryRepository);
    // Stock is taken with one guarded update per lot (main #279), not by saving the lot.
    ReflectionTestUtils.setField(checkoutService, "mongoTemplate", inventoryTemplate);
    org.mockito.Mockito.lenient()
        .when(
            inventoryTemplate.updateFirst(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.UpdateDefinition.class),
                org.mockito.ArgumentMatchers.eq(com.inventory.product.domain.model.Inventory.class)))
        .thenReturn(com.mongodb.client.result.UpdateResult.acknowledged(1, 1L, null));
  }

  @Test
  void cashReceivedIsRecordedWithTheChange() {
    purchases.seed(bill("60.00"));

    settle("CASH", "100");

    Purchase stored = purchases.read(BILL_ID);
    assertEquals(0, new BigDecimal("100.00").compareTo(stored.getCashReceived()));
    assertEquals(0, new BigDecimal("40.00").compareTo(stored.getChangeReturned()));
    assertEquals(0, new BigDecimal("60.00").compareTo(stored.getCashAmount()), "the books still see the cash due");
  }

  @Test
  void blankCustomerPaidRecordsNothing() {
    purchases.seed(bill("60.00"));

    settle("CASH", null);

    Purchase stored = purchases.read(BILL_ID);
    assertNull(stored.getCashReceived());
    assertNull(stored.getChangeReturned());
    assertEquals(PurchaseStatus.COMPLETED, stored.getStatus());
  }

  @Test
  void exactCashStoresZeroChange() {
    purchases.seed(bill("60.00"));

    settle("CASH", "60");

    assertEquals(0, BigDecimal.ZERO.compareTo(purchases.read(BILL_ID).getChangeReturned()));
  }

  @Test
  void lessThanTheCashDueIsRefusedBeforeAnInvoiceNumberIsDrawn() {
    purchases.seed(bill("60.00"));

    assertThrows(ValidationException.class, () -> settle("CASH", "50"));

    verify(sequence, never()).getNextInvoiceNo(anyString());
    assertEquals(PurchaseStatus.PENDING, purchases.read(BILL_ID).getStatus());
  }

  @Test
  void aTypoedAmountIsRefusedBeforeAnInvoiceNumberIsDrawn() {
    purchases.seed(bill("1350.00"));

    assertThrows(ValidationException.class, () -> settle("CASH", "15500"));
    verify(sequence, never()).getNextInvoiceNo(anyString());

    settle("CASH", "1550");
    assertEquals(0, new BigDecimal("200.00").compareTo(purchases.read(BILL_ID).getChangeReturned()));
  }

  @Test
  void customerPaidOnAnOnlineSaleIsRefused() {
    purchases.seed(bill("60.00"));

    ValidationException e = assertThrows(ValidationException.class, () -> settle("ONLINE", "100"));

    assertEquals("Customer paid applies to cash only", e.getMessage());
    verify(sequence, never()).getNextInvoiceNo(anyString());
  }

  @Test
  void aCashOnlineSplitMeasuresChangeAgainstItsCashLeg() {
    purchases.seed(bill("100.00"));
    UpdatePurchaseStatusRequest request = request("CASH_ONLINE", "500");
    request.setCashAmount(new BigDecimal("40"));
    request.setOnlineAmount(new BigDecimal("60"));

    checkoutService.updatePurchaseStatus(request, httpRequest());

    Purchase stored = purchases.read(BILL_ID);
    assertEquals(0, new BigDecimal("460.00").compareTo(stored.getChangeReturned()));
    assertEquals(0, new BigDecimal("60").compareTo(stored.getOnlineAmount()));
  }

  @Test
  void aTableBillMeasuresChangeAgainstTheCounterCashNotThePrepaidCash() {
    // Bill 460, the guest prepaid 200 cash, 260 is due now. 500 handed over is 240 back
    // (measured against the full 460 it would be 40; 300 would be refused).
    CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
    CafeTableOrder sent = new CafeTableOrder();
    sent.setStatus(CafeTableOrderStatus.SENT);
    CafeTableOrder.Payment prepaid = new CafeTableOrder.Payment();
    prepaid.setMode("CASH");
    prepaid.setAmount(new BigDecimal("200"));
    sent.getPayments().add(prepaid);
    when(orders.findByGroupId("g1")).thenReturn(List.of(sent));
    ReflectionTestUtils.setField(checkoutService, "cafePrepaid", new CafeTablePrepaid(orders));
    Purchase table = bill("460.00");
    table.setCafeTableGroupId("g1");
    purchases.seed(table);

    settle("CASH", "500");

    Purchase stored = purchases.read(BILL_ID);
    assertEquals(0, new BigDecimal("240.00").compareTo(stored.getChangeReturned()));
    assertEquals(0, new BigDecimal("460.00").compareTo(stored.getCashAmount()), "the bill's cash leg includes the prepaid 200");
  }

  @Test
  void aRetriedTableBillStartsFromTheSplitTheCallerSent() {
    // Bill 460, 200 UPI prepaid, 260 cash at the counter. A write conflict runs the settlement
    // again with the same request object; prepaid must not be counted twice.
    CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
    CafeTableOrder sent = new CafeTableOrder();
    sent.setStatus(CafeTableOrderStatus.SENT);
    CafeTableOrder.Payment prepaid = new CafeTableOrder.Payment();
    prepaid.setMode("UPI");
    prepaid.setAmount(new BigDecimal("200"));
    sent.getPayments().add(prepaid);
    when(orders.findByGroupId("g1")).thenReturn(List.of(sent));
    ReflectionTestUtils.setField(checkoutService, "cafePrepaid", new CafeTablePrepaid(orders));
    UpdatePurchaseStatusRequest request = request("CASH", "500");

    for (int attempt = 0; attempt < 2; attempt++) {
      Purchase table = bill("460.00");
      table.setCafeTableGroupId("g1");
      purchases.seed(table); // the failed attempt's write was rolled back
      checkoutService.updatePurchaseStatus(request, httpRequest());

      Purchase stored = purchases.read(BILL_ID);
      assertEquals(0, new BigDecimal("260.00").compareTo(stored.getCashAmount()), "attempt " + attempt);
      assertEquals(0, new BigDecimal("200.00").compareTo(stored.getOnlineAmount()), "attempt " + attempt);
      assertEquals(0, new BigDecimal("240.00").compareTo(stored.getChangeReturned()), "attempt " + attempt);
    }
    assertNull(request.getCashAmount(), "the caller's request is left as it was sent");
  }

  @Test
  void aTableBillWithAnExplicitSplitMeasuresChangeAgainstItsCashLeg() {
    CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
    CafeTableOrder sent = new CafeTableOrder();
    sent.setStatus(CafeTableOrderStatus.SENT);
    CafeTableOrder.Payment prepaid = new CafeTableOrder.Payment();
    prepaid.setMode("CASH");
    prepaid.setAmount(new BigDecimal("200"));
    sent.getPayments().add(prepaid);
    when(orders.findByGroupId("g1")).thenReturn(List.of(sent));
    ReflectionTestUtils.setField(checkoutService, "cafePrepaid", new CafeTablePrepaid(orders));
    Purchase table = bill("460.00");
    table.setCafeTableGroupId("g1");
    purchases.seed(table);
    UpdatePurchaseStatusRequest request = request("CASH_ONLINE", "200");
    request.setCashAmount(new BigDecimal("100"));
    request.setOnlineAmount(new BigDecimal("160"));

    checkoutService.updatePurchaseStatus(request, httpRequest());

    assertEquals(0, new BigDecimal("100.00").compareTo(purchases.read(BILL_ID).getChangeReturned()));
  }

  @Test
  void thePreviewReturnsTheChangeAndRefusesWhatCompletionWouldRefuse() {
    com.inventory.product.rest.dto.request.PreviewCashChangeRequest p =
        new com.inventory.product.rest.dto.request.PreviewCashChangeRequest();
    p.setCashDue(new BigDecimal("1350"));
    p.setCashReceived(new BigDecimal("1550"));
    assertEquals(0, new BigDecimal("200.00").compareTo(checkoutService.previewCashChange(p).getChangeReturned()));

    p.setCashReceived(new BigDecimal("1000"));
    assertThrows(ValidationException.class, () -> checkoutService.previewCashChange(p));

    p.setCashReceived(null);
    assertNull(checkoutService.previewCashChange(p).getChangeReturned());
  }

  // ---- ending the table's session

  @Test
  void aRefusedSettlementOfATableBillWritesNothing() {
    CafeTableSessionEnd sessionEnd = withSessionEnd();
    doThrow(new ValidationException("waiting")).when(sessionEnd).assertCanEnd(any());
    purchases.seed(tableBill(PurchaseStatus.PENDING));

    assertThrows(ValidationException.class, () -> settle("CASH", null));

    assertEquals(PurchaseStatus.PENDING, purchases.read(BILL_ID).getStatus());
    verify(sequence, never()).getNextInvoiceNo(anyString());
    verify(sessionEnd, never()).end(any(), any(), any());
  }

  @Test
  void endRunsOnlyAfterCommit() {
    CafeTableSessionEnd sessionEnd = withSessionEnd();
    purchases.seed(tableBill(PurchaseStatus.PENDING));
    TransactionSynchronizationManager.initSynchronization();
    TransactionSynchronizationManager.setActualTransactionActive(true);
    try {
      settle("CASH", null);
      verify(sessionEnd, never()).end(any(), any(), any());

      TransactionSynchronizationManager.getSynchronizations()
          .forEach(TransactionSynchronization::afterCommit);
      verify(sessionEnd).end(any(), eq("SETTLED"), eq(USER_ID));
    } finally {
      TransactionSynchronizationManager.clear();
    }
  }

  @Test
  void aFailingEndDoesNotFailThePayment() {
    CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
    MongoTemplate broken = mock(MongoTemplate.class);
    when(broken.findAndModify(any(), any(), eq(CafeTableGroup.class)))
        .thenThrow(new IllegalStateException("db"));
    ReflectionTestUtils.setField(
        checkoutService,
        "cafeSessionEnd",
        new CafeTableSessionEnd(
            orders, broken, mock(CafeTableClaim.class), new CafeTablePrepaid(orders),
            mock(CafeStockHoldService.class), mock(ShopVouchers.class)));
    purchases.seed(tableBill(PurchaseStatus.PENDING));

    settle("CASH", null);

    verify(broken).findAndModify(any(), any(), eq(CafeTableGroup.class));
    assertEquals(PurchaseStatus.COMPLETED, purchases.read(BILL_ID).getStatus());
  }

  @Test
  void cancellingByStatusUpdateIsCheckedToo() {
    CafeTableSessionEnd sessionEnd = withSessionEnd();
    doThrow(new ValidationException("Hand back the guest's payment first."))
        .doNothing().when(sessionEnd).assertCanCancel(any());
    purchases.seed(tableBill(PurchaseStatus.CREATED));
    UpdatePurchaseStatusRequest cancel = request("CASH", null);
    cancel.setStatus(PurchaseStatus.CANCELLED);

    assertThrows(
        ValidationException.class, () -> checkoutService.updatePurchaseStatus(cancel, httpRequest()));
    assertEquals(PurchaseStatus.CREATED, purchases.read(BILL_ID).getStatus());

    checkoutService.updatePurchaseStatus(cancel, httpRequest());
    assertEquals(PurchaseStatus.CANCELLED, purchases.read(BILL_ID).getStatus());
    verify(sessionEnd).end(any(), eq("CANCELLED"), eq(USER_ID));

    checkoutService.updatePurchaseStatus(cancel, httpRequest());
    verify(sessionEnd, times(1)).end(any(), any(), any());
  }

  @Test
  void holdingATableBillForPaymentEndsNothing() {
    CafeTableSessionEnd sessionEnd = withSessionEnd();
    purchases.seed(tableBill(PurchaseStatus.CREATED));
    UpdatePurchaseStatusRequest hold = request("CASH", null);
    hold.setStatus(PurchaseStatus.PENDING);

    checkoutService.updatePurchaseStatus(hold, httpRequest());

    verifyNoInteractions(sessionEnd);
  }

  private CafeTableSessionEnd withSessionEnd() {
    CafeTableSessionEnd sessionEnd = mock(CafeTableSessionEnd.class);
    ReflectionTestUtils.setField(checkoutService, "cafeSessionEnd", sessionEnd);
    return sessionEnd;
  }

  private static Purchase tableBill(PurchaseStatus status) {
    Purchase table = bill("60.00");
    table.setCafeTableGroupId("g1");
    table.setStatus(status);
    return table;
  }

  // ------------------------------------------------------------------- helpers

  private void settle(String method, String cashReceived) {
    checkoutService.updatePurchaseStatus(request(method, cashReceived), httpRequest());
  }

  private static UpdatePurchaseStatusRequest request(String method, String cashReceived) {
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();
    request.setPurchaseId(BILL_ID);
    request.setStatus(PurchaseStatus.COMPLETED);
    request.setPaymentMethod(method);
    request.setCashReceived(cashReceived == null ? null : new BigDecimal(cashReceived));
    return request;
  }

  private static HttpServletRequest httpRequest() {
    HttpServletRequest http = mock(HttpServletRequest.class);
    when(http.getAttribute("shopId")).thenReturn(SHOP_ID);
    when(http.getAttribute("userId")).thenReturn(USER_ID);
    return http;
  }

  /** An open bill with one line, in the middle of checkout. */
  private static Purchase bill(String grandTotal) {
    Purchase bill = new Purchase();
    bill.setId(BILL_ID);
    bill.setShopId(SHOP_ID);
    bill.setUserId(USER_ID);
    bill.setStatus(PurchaseStatus.PENDING);
    bill.setBillingMode(BillingMode.REGULAR);
    bill.setGrandTotal(new BigDecimal(grandTotal));
    bill.setCreatedAt(Instant.now());
    bill.setUpdatedAt(Instant.now());

    PurchaseItem tea = new PurchaseItem();
    tea.setLineRef("a1");
    tea.setSellableRef("menu:tea");
    tea.setSellMode("menu");
    tea.setName("Tea");
    tea.setBaseQuantity(2);
    tea.setQuantity(BigDecimal.valueOf(2));
    tea.setSaleUnit("UNIT");
    tea.setPriceToRetail(new BigDecimal(grandTotal));
    tea.setTotalAmount(new BigDecimal(grandTotal));
    bill.setItems(new ArrayList<>(List.of(tea)));
    return bill;
  }
}
