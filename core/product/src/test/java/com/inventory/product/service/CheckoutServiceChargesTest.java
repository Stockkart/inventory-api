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
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.UpdateCartChargesRequest;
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

/**
 * Delivery and other charges on a sale bill: the totals they move, the totals they must not move,
 * and the bills that may not take them.
 */
class CheckoutServiceChargesTest {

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

  // ------------------------------------------------------------------ totals

  @Test
  void specWorkedExample_deliveryAtTheItemsRatesMovesTaxAndTotal() {
    // ₹1,000 at 18 %, delivery ₹50 at the items' rates: 94.50 + 94.50 GST, ₹1,239 to pay.
    Purchase bill = openBill();
    List<PurchaseItem> items = List.of(line("a", "1000", 1, "9"));
    bill.setDeliveryCharge(bd("50"));
    bill.setDeliveryChargeGst(ChargeGst.itemRates());

    checkoutService.applyCartTotals(bill, new ArrayList<>(items), BillingMode.REGULAR);

    assertMoney("1000.00", bill.getSubTotal());
    assertMoney("94.50", bill.getCgstAmount());
    assertMoney("94.50", bill.getSgstAmount());
    assertMoney("189.00", bill.getTaxTotal());
    assertMoney("9.00", bill.getChargesTax());
    assertMoney("1239", bill.getGrandTotal());
    // The goods' own figures do not move.
    assertMoney("1000.00", bill.getRevenueBeforeTax());
  }

  @Test
  void withoutChargesEveryFigureIsAsBefore() {
    Purchase bill = openBill();
    List<PurchaseItem> items = List.of(line("a", "1000", 1, "9"));
    checkoutService.applyCartTotals(bill, new ArrayList<>(items), BillingMode.REGULAR);
    assertMoney("90.00", bill.getCgstAmount());
    assertMoney("180.00", bill.getTaxTotal());
    assertNull(bill.getChargesTax());
    assertMoney("1180", bill.getGrandTotal());
  }

  @Test
  void shopWithoutGstinAddsTheChargePlain() {
    shop.setGstinNo(null);
    Purchase bill = openBill();
    bill.setDeliveryCharge(bd("50"));
    bill.setDeliveryChargeGst(ChargeGst.fixed(18));
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(line("a", "1000", 1, "9"))),
        BillingMode.REGULAR);
    assertNull(bill.getChargesTax());
    assertMoney("180.00", bill.getTaxTotal());
    assertMoney("1230", bill.getGrandTotal());
  }

  @Test
  void shopsRememberedChoiceAppliesWhenTheBillHasNone_andDefaultIsItemsRates() {
    Purchase bill = openBill();
    bill.setOtherCharges(bd("100"));
    // Nothing remembered: the items' rates (18 %).
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(line("a", "1000", 1, "9"))),
        BillingMode.REGULAR);
    assertMoney("18.00", bill.getChargesTax());
    // Remembered "No GST": the charge is plain.
    shop.setDefaultSaleOtherChargesGst(ChargeGst.none());
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(line("a", "1000", 1, "9"))),
        BillingMode.REGULAR);
    assertNull(bill.getChargesTax());
    assertMoney("1280", bill.getGrandTotal());
  }

  @Test
  void aChargeRecordedOnlyStaysOnTheBillButOutOfTheTotalAndTheTax() {
    Purchase bill = openBill();
    bill.setDeliveryCharge(bd("50"));
    bill.setDeliveryChargeGst(ChargeGst.offInvoice());
    bill.setOtherCharges(bd("100"));
    bill.setOtherChargesGst(ChargeGst.fixed(18));
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(line("a", "1000", 1, "9"))),
        BillingMode.REGULAR);
    assertMoney("50.00", bill.getDeliveryCharge(), "kept on the bill");
    assertMoney("18.00", bill.getChargesTax(), "only the other charge is taxed");
    assertMoney("1298", bill.getGrandTotal()); // 1000 + 180 + 100 + 18, no delivery
  }

  @Test
  void anEstimateAddsChargesPlainWhateverTheShopRemembers() {
    shop.setDefaultSaleDeliveryChargeGst(ChargeGst.offInvoice());
    Purchase bill = openBill();
    bill.setDocumentType(DocumentType.ESTIMATE);
    bill.setDeliveryCharge(bd("50"));
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(line("a", "1000", 1, "9"))),
        BillingMode.REGULAR);
    assertNull(bill.getChargesTax());
    assertMoney("1230", bill.getGrandTotal());
  }

  // ---------------------------------------------------------------- endpoint

  @Test
  void settingChargesOnAnOpenBillWritesTheMoneyAndKeepsTheLines() {
    Purchase seeded = openBill();
    seeded.getItems().add(line("a", "1000", 1, "9"));
    purchases.seed(seeded);

    UpdateCartChargesRequest request = new UpdateCartChargesRequest();
    request.setPurchaseId(BILL_ID);
    request.setDeliveryCharge(bd("50"));
    request.setDeliveryChargeGst(ChargeGst.itemRates());
    request.setOtherCharges(bd("100"));
    request.setOtherChargesGst(ChargeGst.fixed(18));
    checkoutService.updateCharges(request, httpRequest);

    Purchase after = purchases.read(BILL_ID);
    assertMoney("50.00", after.getDeliveryCharge());
    assertMoney("100.00", after.getOtherCharges());
    assertMoney("27.00", after.getChargesTax());
    assertMoney("1357", after.getGrandTotal()); // 1000 + 180 + 50 + 100 + 27
    assertEquals(1, after.getItems().size(), "the lines are untouched");
    assertTrue(!purchases.fullReplaceUsed(), "scalars only, never a full replace");
  }

  @Test
  void zeroRemovesAChargeAndClearGoesBackToTheShopsChoice() {
    Purchase seeded = openBill();
    seeded.getItems().add(line("a", "1000", 1, "9"));
    seeded.setDeliveryCharge(bd("50"));
    seeded.setDeliveryChargeGst(ChargeGst.fixed(5));
    purchases.seed(seeded);

    UpdateCartChargesRequest request = new UpdateCartChargesRequest();
    request.setPurchaseId(BILL_ID);
    request.setDeliveryCharge(BigDecimal.ZERO);
    request.setClearDeliveryChargeGst(true);
    checkoutService.updateCharges(request, httpRequest);

    Purchase after = purchases.read(BILL_ID);
    assertNull(after.getDeliveryCharge());
    assertNull(after.getDeliveryChargeGst());
    assertNull(after.getChargesTax());
    assertMoney("1180", after.getGrandTotal());
  }

  @Test
  void aCompletedBillRefusesCharges() {
    Purchase seeded = openBill();
    seeded.setStatus(PurchaseStatus.COMPLETED);
    purchases.seed(seeded);
    UpdateCartChargesRequest request = new UpdateCartChargesRequest();
    request.setPurchaseId(BILL_ID);
    request.setDeliveryCharge(bd("50"));
    BaseException e = assertThrows(BaseException.class,
        () -> checkoutService.updateCharges(request, httpRequest));
    assertEquals(ErrorCode.BILL_NOT_OPEN, e.getErrorCode());
  }

  @Test
  void badAmountsAndBadChoicesAreRefusedBeforeAnythingIsRead() {
    UpdateCartChargesRequest negative = new UpdateCartChargesRequest();
    negative.setPurchaseId(BILL_ID);
    negative.setDeliveryCharge(bd("-1"));
    assertThrows(ValidationException.class, () -> checkoutService.updateCharges(negative, httpRequest));

    UpdateCartChargesRequest fixedWithoutRate = new UpdateCartChargesRequest();
    fixedWithoutRate.setPurchaseId(BILL_ID);
    fixedWithoutRate.setOtherChargesGst(new ChargeGst(com.inventory.common.constants.ChargeGstMode.FIXED, null));
    assertThrows(ValidationException.class,
        () -> checkoutService.updateCharges(fixedWithoutRate, httpRequest));

    UpdateCartChargesRequest tooPrecise = new UpdateCartChargesRequest();
    tooPrecise.setPurchaseId(BILL_ID);
    tooPrecise.setDeliveryCharge(bd("10.005"));
    assertThrows(ValidationException.class, () -> checkoutService.updateCharges(tooPrecise, httpRequest));
  }
}
