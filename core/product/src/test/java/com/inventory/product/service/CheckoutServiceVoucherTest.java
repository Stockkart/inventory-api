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
import com.inventory.loyalty.api.ShopVouchers;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import com.inventory.product.domain.model.BillVoucher;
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

/** A shop voucher on a sale bill: it lowers what is paid and the GST with it. */
class CheckoutServiceVoucherTest {

  private static final String SHOP_ID = "shop-1";
  private static final String BILL_ID = "bill-7";

  private InMemoryPurchases purchases;
  private CheckoutService checkoutService;
  private final Shop shop = new Shop();
  private HttpServletRequest httpRequest;
  private final ShopVouchers vouchers = mock(ShopVouchers.class);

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
    ReflectionTestUtils.setField(checkoutService, "shopVouchers", vouchers);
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

  private static BillVoucher voucher(BillVoucher.Type type, String value, String max, String min) {
    BillVoucher v = new BillVoucher();
    v.setCode("SAVE");
    v.setType(type);
    v.setValue(bd(value));
    v.setMaxDiscount(max == null ? null : bd(max));
    v.setMinimumBill(min == null ? null : bd(min));
    return v;
  }

  private Purchase billed(BillVoucher v, PurchaseItem... items) {
    Purchase bill = new Purchase();
    bill.setShopId(SHOP_ID);
    bill.setVoucher(v);
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(items)), BillingMode.REGULAR);
    return bill;
  }

  @Test
  void flatVoucherTakesExactlyThatMuchOffAndTheGstInIt() {
    // 1000 + 5% = 1050; 100 off leaves 950, of which 45.24 is GST
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "100", null, null), line("a", "1000", 1, "2.5"));

    assertMoney("950", bill.getGrandTotal());
    assertMoney("45.24", bill.getTaxTotal());
    assertMoney("100.00", bill.getVoucher().getDiscount());
  }

  @Test
  void percentVoucherStopsAtItsMaximum() {
    Purchase bill = billed(voucher(BillVoucher.Type.PERCENT, "10", "50", null), line("a", "1000", 1, "2.5"));

    assertMoney("1000", bill.getGrandTotal());
    assertMoney("50.00", bill.getVoucher().getDiscount());
  }

  @Test
  void belowTheMinimumBillNothingComesOff() {
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "100", null, "2000"), line("a", "1000", 1, "2.5"));

    assertMoney("1050", bill.getGrandTotal());
    assertMoney("0", bill.getVoucher().getDiscount());
  }

  @Test
  void aVoucherBiggerThanTheGoodsLeavesOneRupeeOfTaxableValue() {
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "5000", null, null), line("a", "1000", 1, "2.5"));

    assertMoney("1.00", bill.getSubTotal().subtract(bill.getSaleAdditionalDiscountTotal()));
  }

  @Test
  void deliveryIsNeverDiscounted() {
    Purchase bill = new Purchase();
    bill.setShopId(SHOP_ID);
    bill.setVoucher(voucher(BillVoucher.Type.PERCENT, "50", null, null));
    bill.setDeliveryCharge(bd("40"));
    bill.setDeliveryChargeGst(ChargeGst.offInvoice());
    checkoutService.applyCartTotals(
        bill, new ArrayList<>(List.of(line("a", "100", 1, "0"))), BillingMode.BASIC);

    assertMoney("50.00", bill.getVoucher().getDiscount());
  }

  @Test
  void takingTheVoucherOffPutsTheBillBack() {
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "100", null, null), line("a", "1000", 1, "2.5"));
    bill.setVoucher(null);

    checkoutService.applyCartTotals(bill, bill.getItems(), BillingMode.REGULAR);

    assertMoney("1050", bill.getGrandTotal());
  }

  @Test
  void returningEverythingRefundsWhatWasPaid() {
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "100", null, null), line("a", "500", 2, "2.5"));
    PurchaseItem sold = bill.getItems().get(0);
    sold.setBaseQuantity(2);

    SalesReturnValuation.LineAmounts back =
        SalesReturnValuation.lineAmounts(sold, 2, 2, BillingMode.REGULAR, false, true);

    assertMoney("950.00", back.lineTotal());
  }

  private static PurchaseItem oneItem() {
    return line("a", "1000", 1, "2.5");
  }

  private Purchase openBillWith(PurchaseItem item) {
    Purchase bill = new Purchase();
    bill.setId(BILL_ID);
    bill.setShopId(SHOP_ID);
    bill.setUserId("user-1");
    bill.setStatus(PurchaseStatus.CREATED);
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(item)), BillingMode.REGULAR);
    purchases.seed(bill);
    return bill;
  }

  @Test
  void applyingACodeRepricesTheOpenBillAndTakingItOffPutsItBack() {
    openBillWith(oneItem());
    when(vouchers.terms(SHOP_ID, "SAVE", null))
        .thenReturn(new ShopVouchers.Terms("SAVE", false, bd("100"), null, null));

    checkoutService.setVoucher(BILL_ID, "SAVE", httpRequest);
    assertMoney("950", purchases.read(BILL_ID).getGrandTotal());

    checkoutService.setVoucher(BILL_ID, null, httpRequest);
    assertMoney("1050", purchases.read(BILL_ID).getGrandTotal());
    assertNull(purchases.read(BILL_ID).getVoucher());
  }

  @Test
  void noVoucherOnAnEstimate() {
    Purchase estimate = openBillWith(oneItem());
    estimate.setDocumentType(DocumentType.ESTIMATE);
    purchases.seed(estimate);

    assertThrows(ValidationException.class, () -> checkoutService.setVoucher(BILL_ID, "SAVE", httpRequest));
  }

  @Test
  void aUseIsCountedOnlyWhenTheVoucherTookSomethingOff() {
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "100", null, "5000"), oneItem());
    bill.setId(BILL_ID);
    checkoutService.redeemVoucher(SHOP_ID, bill);
    verify(vouchers, never()).redeem(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.any());

    bill.getVoucher().setDiscount(bd("100"));
    checkoutService.redeemVoucher(SHOP_ID, bill);
    verify(vouchers).redeem(SHOP_ID, "SAVE", BILL_ID, null);
  }

  @Test
  void theLineAmountsAndTheInvoiceTaxSummaryCarryTheVoucher() {
    // 1000 + 18% = 1180; 118 off leaves 1062: taxable 900, GST 162
    Purchase bill = billed(voucher(BillVoucher.Type.FLAT, "118", null, null), line("a", "1000", 1, "9"));

    assertMoney("1062.00", bill.getItems().get(0).getTotalAmount());
    var summary = SaleTaxBreakdown.of(bill).orElseThrow();
    assertMoney("900.00", summary.getTaxableValue());

    bill.setVoucher(null);
    checkoutService.applyCartTotals(bill, bill.getItems(), BillingMode.REGULAR);
    assertMoney("1180.00", bill.getItems().get(0).getTotalAmount());
  }
}
