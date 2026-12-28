package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.OrderVoucher;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.UpdateCartChargesRequest;
import com.inventory.product.utils.SaleTaxBreakdown;
import com.inventory.product.validation.CheckoutValidator;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A voucher on a customer's order lines: it lowers what is paid and the GST with it. */
class CheckoutServiceVoucherTest {

  private static final String SHOP_ID = "shop-1";
  private static final String BILL_ID = "bill-7";

  private InMemoryPurchases purchases;
  private CheckoutService checkoutService;
  private final Shop shop = new Shop();
  private HttpServletRequest httpRequest;

  @BeforeEach
  void setUp() {
    purchases = new InMemoryPurchases();
    checkoutService = new CheckoutService();
    shop.setShopId(SHOP_ID);
    shop.setGstinNo("29ABCDE1234F1ZW");
    ShopRepository shopRepository = mock(ShopRepository.class);
    when(shopRepository.findById(anyString())).thenReturn(Optional.of(shop));
    ReflectionTestUtils.setField(checkoutService, "shopRepository", shopRepository);
    ReflectionTestUtils.setField(checkoutService, "purchaseMapper", mock(PurchaseMapper.class));
    ReflectionTestUtils.setField(checkoutService, "purchaseRepository", purchases.repository());
    ReflectionTestUtils.setField(checkoutService, "checkoutValidator", new CheckoutValidator());
    ReflectionTestUtils.setField(
        checkoutService,
        "purchaseTargetedWriter",
        new PurchaseTargetedWriter(purchases.mongoTemplate()));
    httpRequest = mock(HttpServletRequest.class);
    when(httpRequest.getAttribute("shopId")).thenReturn(SHOP_ID);
    when(httpRequest.getAttribute("userId")).thenReturn("user-1");
  }

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  private static void assertMoney(String expected, BigDecimal actual, String why) {
    assertEquals(0, bd(expected).compareTo(actual), why + ": expected " + expected + " but was " + actual);
  }

  private static Purchase openBill() {
    Purchase bill = new Purchase();
    bill.setId(BILL_ID);
    bill.setShopId(SHOP_ID);
    bill.setUserId("user-1");
    bill.setStatus(PurchaseStatus.CREATED);
    bill.setDocumentType(DocumentType.SALE);
    bill.setBillingMode(BillingMode.REGULAR);
    bill.setItems(new ArrayList<>());
    bill.setCreatedAt(Instant.now());
    bill.setUpdatedAt(Instant.now());
    return bill;
  }

  /** A line priced before tax (not at MRP). */
  private static PurchaseItem line(String ref, String price, int qty, String halfGst) {
    PurchaseItem item = new PurchaseItem();
    item.setLineRef(ref);
    item.setMongoInventoryId("inv-" + ref);
    item.setName("item " + ref);
    item.setHsn("1902");
    item.setPriceToRetail(bd(price));
    item.setMaximumRetailPrice(bd(price).multiply(bd("2")));
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    return item;
  }

  private static OrderVoucher voucher(boolean percent, String value, String max, String min) {
    OrderVoucher v = new OrderVoucher();
    v.setCode("SAVE");
    v.setPercent(percent);
    v.setValue(bd(value));
    v.setMaxDiscount(max == null ? null : bd(max));
    v.setMinimumBill(min == null ? null : bd(min));
    return v;
  }

  private Purchase billed(List<PurchaseItem> items) {
    Purchase bill = new Purchase();
    bill.setShopId(SHOP_ID);
    checkoutService.applyCartTotals(bill, items, BillingMode.REGULAR);
    return bill;
  }

  private Purchase ordered(OrderVoucher v, PurchaseItem... items) {
    List<PurchaseItem> lines = new ArrayList<>(List.of(items));
    checkoutService.applyVoucherToLines(SHOP_ID, lines, v);
    return billed(lines);
  }

  @Test
  void flatVoucherTakesExactlyThatMuchOffAndTheGstInIt() {
    // 1000 + 5% = 1050; 100 off leaves 950, of which 45.24 is GST
    OrderVoucher v = voucher(false, "100", null, null);
    Purchase bill = ordered(v, line("a", "1000", 1, "2.5"));

    assertMoney("950", bill.getGrandTotal());
    assertMoney("45.24", bill.getTaxTotal());
    assertMoney("100.00", v.getDiscount());
    assertMoney("950.00", bill.getItems().get(0).getTotalAmount());
    // the order screens list the line at its own price and show the voucher once, below
    assertMoney("1050.00", bill.getItems().get(0).amountBeforeVoucher());
  }

  @Test
  void percentVoucherStopsAtItsMaximum() {
    OrderVoucher v = voucher(true, "10", "50", null);

    assertMoney("1000", ordered(v, line("a", "1000", 1, "2.5")).getGrandTotal());
    assertMoney("50.00", v.getDiscount());
  }

  @Test
  void belowTheMinimumNothingComesOff() {
    OrderVoucher v = voucher(false, "100", null, "2000");

    assertMoney("1050", ordered(v, line("a", "1000", 1, "2.5")).getGrandTotal());
    assertMoney("0", v.getDiscount());
  }

  @Test
  void aVoucherBiggerThanTheOrderLeavesOneRupeeOfTaxableValue() {
    Purchase bill = ordered(voucher(false, "5000", null, null), line("a", "1000", 1, "2.5"));

    assertMoney("1.00", bill.getSubTotal().subtract(bill.getSaleAdditionalDiscountTotal()));
  }

  @Test
  void theDiscountStaysTheSameRupeesWhenTheCashierAddsToTheBill() {
    Purchase bill = ordered(voucher(false, "100", null, null), line("a", "1000", 1, "2.5"));
    List<PurchaseItem> lines = new ArrayList<>(bill.getItems());
    lines.get(0).setQuantity(BigDecimal.valueOf(2));
    lines.add(line("b", "200", 1, "2.5"));

    // 2000 + 200 and 5% GST = 2310, less the same 100
    assertMoney("2210", billed(lines).getGrandTotal());
  }

  @Test
  void theInvoiceTaxSummaryCarriesTheVoucher() {
    Purchase bill = ordered(voucher(false, "118", null, null), line("a", "1000", 1, "9"));

    assertMoney("900.00", SaleTaxBreakdown.of(bill).orElseThrow().getTaxableValue());
  }

  @Test
  void returningEverythingRefundsWhatWasPaid() {
    PurchaseItem sold = ordered(voucher(false, "100", null, null), line("a", "500", 2, "2.5")).getItems().get(0);
    sold.setBaseQuantity(2);

    SalesReturnValuation.LineAmounts back =
        SalesReturnValuation.lineAmounts(sold, 2, 2, BillingMode.REGULAR, false, true);

    assertMoney("950.00", back.lineTotal());
  }

  @Test
  void aLineCutFromFourToTwoKeepsHalfTheRupeesAndAddingKeepsThemAll() {
    PurchaseItem tea = line("tea", "100", 4, "2.5");
    tea.setBaseQuantity(4);
    OrderVoucher v = voucher(true, "50", null, null);
    PurchaseItem sold = ordered(v, tea).getItems().get(0);
    assertMoney("210.00", sold.getTotalAmount());

    sold.setQuantity(BigDecimal.valueOf(2));
    sold.setBaseQuantity(2);
    assertMoney("105", billed(new ArrayList<>(List.of(sold))).getGrandTotal());

    sold.setQuantity(BigDecimal.valueOf(6));
    sold.setBaseQuantity(6);
    assertMoney("420", billed(new ArrayList<>(List.of(sold))).getGrandTotal());
    // working the same bill out again changes nothing
    assertMoney("420", billed(new ArrayList<>(List.of(sold))).getGrandTotal());
  }

  @Test
  void aRebuiltCartLineKeepsItsVoucher() {
    PurchaseItem from = line("a", "100", 4, "2.5");
    from.setVoucherCode("SAVE");
    from.setVoucherOff(bd("10"));
    from.setVoucherQuantity(bd("4"));
    PurchaseItem to = new PurchaseItem();

    ReflectionTestUtils.invokeMethod(checkoutService, "carryKitchenState", from, to);

    assertEquals("SAVE", to.getVoucherCode());
    assertMoney("10", to.getVoucherOff());
    assertMoney("4", to.getVoucherQuantity());
  }

  @Test
  void anEditedOrderCarriesTheVoucherToItsNewLines() {
    PurchaseItem tea = line("tea", "100", 4, "2.5");
    tea.setBaseQuantity(4);
    tea.setSellableRef("menu:tea");
    OrderVoucher v = voucher(true, "50", null, null);
    PurchaseItem old = ordered(v, tea).getItems().get(0);
    PurchaseItem next = line("tea", "100", 2, "2.5");
    next.setBaseQuantity(2);
    next.setSellableRef("menu:tea");

    checkoutService.carryVoucher(SHOP_ID, List.of(old), new ArrayList<>(List.of(next)), v);

    assertMoney("105.00", v.getDiscount());
    assertMoney("105.00", next.getTotalAmount());
  }
}
