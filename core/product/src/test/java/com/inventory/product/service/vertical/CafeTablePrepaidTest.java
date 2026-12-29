package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.validation.CheckoutValidator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

/** A guest who paid first is not charged again; the order amounts and the bill agree to the paisa. */
class CafeTablePrepaidTest {

  private CafeTablePrepaid prepaid;
  private CheckoutService checkout;
  private CafeQrOrderService orderService;

  @BeforeEach
  void setUp() {
    prepaid = new CafeTablePrepaid(mock(CafeTableOrderRepository.class));
    checkout = new CheckoutService();
    Shop shop = new Shop();
    shop.setShopId("shop-1");
    ShopRepository shops = mock(ShopRepository.class);
    Mockito.when(shops.findById(Mockito.anyString())).thenReturn(Optional.of(shop));
    ReflectionTestUtils.setField(checkout, "shopRepository", shops);
    ReflectionTestUtils.setField(checkout, "purchaseMapper", mock(PurchaseMapper.class));
    ReflectionTestUtils.setField(checkout, "checkoutValidator", new CheckoutValidator());
    orderService = Mockito.mock(CafeQrOrderService.class, Mockito.CALLS_REAL_METHODS);
    ReflectionTestUtils.setField(orderService, "checkout", checkout);
  }

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  private static PurchaseItem line(String price, int qty, String halfGst, boolean inclusive) {
    PurchaseItem item = new PurchaseItem();
    item.setSellMode("menu");
    item.setName("Item");
    item.setPriceToRetail(bd(price));
    item.setMaximumRetailPrice(bd(price));
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setBaseQuantity(qty);
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    item.setPriceIncludesGst(inclusive);
    return item;
  }

  private static CafeTableOrder order(CafeTableOrderStatus status, String mode, String paid, PurchaseItem... items) {
    CafeTableOrder o = new CafeTableOrder();
    o.setShopId("shop-1");
    o.setGroupId("g1");
    o.setStatus(status);
    o.setItems(new ArrayList<>(List.of(items)));
    if (paid != null) {
      CafeTableOrder.Payment p = new CafeTableOrder.Payment();
      p.setMode(mode);
      p.setAmount(bd(paid));
      o.getPayments().add(p);
    }
    return o;
  }

  private Purchase bill(BigDecimal total) {
    Purchase b = new Purchase();
    b.setShopId("shop-1");
    b.setCafeTableGroupId("g1");
    b.setGrandTotal(total);
    return b;
  }

  @Test
  void anOrdersAmountIsTheBillsMathRoundedToTheRupee() {
    CafeTableOrder o = order(CafeTableOrderStatus.READY, null, null, line("52.40", 1, "0", false));
    assertMoney("52.00", orderService.amountOf(o));
  }

  @Test
  void twoOrdersOf52p40AreRoundedPerOrderAndTheBillsRoundOffIsLeftToCollect() {
    CafeTableOrder a = order(CafeTableOrderStatus.SENT, "UPI", "52.00", line("52.40", 1, "0", false));
    CafeTableOrder b = order(CafeTableOrderStatus.SENT, "UPI", "52.00", line("52.40", 1, "0", false));
    assertMoney("52.00", orderService.amountOf(a));
    Purchase sell = new Purchase();
    sell.setShopId("shop-1");
    List<PurchaseItem> both = new ArrayList<>(List.of(a.getItems().get(0), b.getItems().get(0)));
    checkout.applyCartTotals(sell, both, BillingMode.REGULAR);
    assertMoney("105", sell.getGrandTotal());
    // Each order was paid its rupee-rounded cost; the rupee the bill adds is left to collect.
    CafeTablePrepaid.Legs legs = CafeTablePrepaid.of(List.of(a, b));
    assertMoney("104.00", legs.total());
    assertMoney("1.00", sell.getGrandTotal().subtract(legs.total()));
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH");
    Purchase bill = bill(sell.getGrandTotal());
    // the folding reads the repo; feed the legs through a repo stub
    CafeTableOrderRepository repo = mock(CafeTableOrderRepository.class);
    Mockito.when(repo.findByGroupId("g1")).thenReturn(List.of(a, b));
    new CafeTablePrepaid(repo).foldIntoSettlement(bill, r);
    assertMoney("1.00", r.getCashAmount());
    assertMoney("104.00", r.getOnlineAmount());
  }

  @Test
  void billTotalsForTheSameLinesAreTheSameInAnOrderAndInSell() {
    PurchaseItem inclusive = line("120", 2, "2.5", true);
    PurchaseItem exclusive = line("99.50", 3, "9", false);
    CafeTableOrder o = order(CafeTableOrderStatus.READY, null, null, inclusive, exclusive);
    BigDecimal amount = orderService.amountOf(o);
    Purchase sell = new Purchase();
    sell.setShopId("shop-1");
    checkout.applyCartTotals(sell, new ArrayList<>(List.of(inclusive, exclusive)), BillingMode.REGULAR);
    assertEquals(0, sell.getGrandTotal().compareTo(amount));
  }

  @Test
  void rejectedOrdersAreNotPrepaidAndRefundsComeOff() {
    CafeTableOrder paid = order(CafeTableOrderStatus.SENT, "CASH", "100");
    CafeTableOrder.Refund refund = new CafeTableOrder.Refund();
    refund.setMode("CASH");
    refund.setAmount(bd("30"));
    paid.getRefunds().add(refund);
    CafeTableOrder rejected = order(CafeTableOrderStatus.REJECTED, "UPI", "50");
    CafeTablePrepaid.Legs legs = CafeTablePrepaid.of(List.of(paid, rejected));
    assertMoney("70", legs.cash());
    assertMoney("0", legs.online());
  }

  private UpdatePurchaseStatusRequest fold(Purchase bill, UpdatePurchaseStatusRequest r, CafeTableOrder... orders) {
    CafeTableOrderRepository repo = mock(CafeTableOrderRepository.class);
    Mockito.when(repo.findByGroupId("g1")).thenReturn(List.of(orders));
    new CafeTablePrepaid(repo).foldIntoSettlement(bill, r);
    return r;
  }

  @Test
  void aFullyPrepaidBillTakesNothingMoreAtTheCounter() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH");
    fold(bill(bd("231")), r, order(CafeTableOrderStatus.SENT, "UPI", "231"));
    assertMoney("0", r.getCashAmount());
    assertMoney("231", r.getOnlineAmount());
    assertMoney("0", r.getCreditAmount());
  }

  @Test
  void aPartlyPrepaidBillTakesOnlyTheBalanceInTheChosenMethod() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("UPI");
    fold(bill(bd("300")), r, order(CafeTableOrderStatus.SENT, "CASH", "100"));
    assertMoney("100", r.getCashAmount());
    assertMoney("200", r.getOnlineAmount());
  }

  @Test
  void anExplicitSplitIsWhatTheCounterTookAndPrepaidIsAddedOnTop() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setCashAmount(bd("50"));
    r.setOnlineAmount(BigDecimal.ZERO);
    fold(bill(bd("300")), r, order(CafeTableOrderStatus.SENT, "UPI", "250"));
    assertMoney("50", r.getCashAmount());
    assertMoney("250", r.getOnlineAmount());
  }

  @Test
  void anItemCancelledAfterKotLeavesANegativeBalanceAndTheLegsNeverExceedTheBill() {
    // Paid 231 up front; a 100 line was cancelled in Sell, so the bill is 131. 100 goes back to the guest.
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH");
    fold(bill(bd("131")), r, order(CafeTableOrderStatus.SENT, "CASH", "231"));
    assertMoney("131", r.getCashAmount().add(r.getOnlineAmount()));
    assertMoney("0", r.getCreditAmount());
  }

  @Test
  void aBillWithNothingPrepaidIsLeftAlone() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH");
    fold(bill(bd("100")), r, order(CafeTableOrderStatus.READY, null, null));
    assertEquals(null, r.getCashAmount());
  }

  @Test
  void aPaidOrderNotYetSentIsNotPrepaidOnTheBill() {
    assertMoney(
        "300",
        CafeTablePrepaid.of(
                List.of(
                    order(CafeTableOrderStatus.SENT, "CASH", "300"),
                    order(CafeTableOrderStatus.READY, "CASH", "200")))
            .total());
  }

  @Test
  void settlementIsRefusedWhileAPaidOrderIsUnsent() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH");
    org.junit.jupiter.api.Assertions.assertThrows(
        ValidationException.class,
        () -> fold(bill(bd("300")), r, order(CafeTableOrderStatus.SENT, "CASH", "300"), order(CafeTableOrderStatus.READY, "CASH", "200")));
  }

  @Test
  void creditPlusCashDefaultsToTheSameLegsSellUses() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CREDIT_CASH");
    fold(bill(bd("300")), r, order(CafeTableOrderStatus.SENT, "UPI", "100"));
    assertMoney("100", r.getOnlineAmount());
    assertMoney("0", r.getCashAmount());
    assertMoney("200", r.getCreditAmount());
  }

  @Test
  void cashPlusOnlineSplitsTheBalanceEvenly() {
    UpdatePurchaseStatusRequest r = new UpdatePurchaseStatusRequest();
    r.setPaymentMethod("CASH_ONLINE");
    fold(bill(bd("300")), r, order(CafeTableOrderStatus.SENT, "UPI", "100"));
    assertMoney("100", r.getCashAmount());
    assertMoney("200", r.getOnlineAmount());
    assertMoney("0", r.getCreditAmount());
  }

  @Test
  void overpaidBillSplitsIntoAmountToCollectAndToReturn() {
    assertMoney("0", CafeTablePrepaid.toCollect(bd("131"), bd("231")));
    assertMoney("100", CafeTablePrepaid.toReturn(bd("131"), bd("231")));
    assertMoney("69", CafeTablePrepaid.toCollect(bd("300"), bd("231")));
    assertMoney("0", CafeTablePrepaid.toReturn(bd("300"), bd("231")));
  }

  @Test
  void theSharedBillDoesNotCountMoneyOfOrdersBilledOnTheirOwn() {
    CafeTableOrder unpaid = order(CafeTableOrderStatus.SENT, null, null, line("300", 1, "0", false));
    CafeTableOrder own = order(CafeTableOrderStatus.SENT, "UPI", "200", line("200", 1, "0", false));
    own.setPaidInFull(true);
    CafeTableOrder waiting = order(CafeTableOrderStatus.READY, "UPI", "200", line("200", 1, "0", false));
    waiting.setPaidInFull(true);
    CafeTableOrderRepository repo = mock(CafeTableOrderRepository.class);
    Mockito.when(repo.findByGroupId("g1")).thenReturn(List.of(unpaid, own, waiting));
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();
    request.setPaymentMethod("CASH");

    new CafeTablePrepaid(repo).foldIntoSettlement(bill(bd("300")), request);

    assertEquals(null, request.getOnlineAmount(), "nothing was prepaid towards this bill");
    assertMoney("0", new CafeTablePrepaid(repo).forBill(bill(bd("300"))).total());
  }

  @Test
  void aPartPaidOrderStillHoldsBackTheSharedBill() {
    CafeTableOrder part = order(CafeTableOrderStatus.READY, "UPI", "50", line("200", 1, "0", false));
    CafeTableOrderRepository repo = mock(CafeTableOrderRepository.class);
    Mockito.when(repo.findByGroupId("g1")).thenReturn(List.of(part));
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();

    assertThrows(
        ValidationException.class,
        () -> new CafeTablePrepaid(repo).foldIntoSettlement(bill(bd("300")), request));
  }

  @Test
  void anOrdersOwnBillCountsOnlyThatOrdersMoney() {
    CafeTableOrder own = order(CafeTableOrderStatus.SENT, "UPI", "200", line("200", 1, "0", false));
    own.setPaidInFull(true);
    CafeTableOrderRepository repo = mock(CafeTableOrderRepository.class);
    Mockito.when(repo.findById("o1")).thenReturn(Optional.of(own));
    Purchase ownBill = bill(bd("200"));
    ownBill.setCafeTableOrderId("o1");
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();
    request.setPaymentMethod("ONLINE");

    new CafeTablePrepaid(repo).foldIntoSettlement(ownBill, request);

    assertMoney("200", request.getOnlineAmount());
    assertMoney("0", request.getCashAmount());
  }
}
