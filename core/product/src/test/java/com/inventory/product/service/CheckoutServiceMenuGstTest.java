package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.validation.CheckoutValidator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * A cafe menu line carries MRP = price. Its frozen {@code priceIncludesGst} decides whether the
 * bill takes the GST out of that price or adds it on top; a line without the flag is billed as it
 * always was (inclusive).
 */
class CheckoutServiceMenuGstTest {

  private CheckoutService checkoutService;

  @BeforeEach
  void setUp() {
    checkoutService = new CheckoutService();
    Shop shop = new Shop();
    shop.setShopId("shop-1");
    ShopRepository shopRepository = mock(ShopRepository.class);
    when(shopRepository.findById(anyString())).thenReturn(Optional.of(shop));
    ReflectionTestUtils.setField(checkoutService, "shopRepository", shopRepository);
    ReflectionTestUtils.setField(checkoutService, "purchaseMapper", mock(PurchaseMapper.class));
    ReflectionTestUtils.setField(checkoutService, "checkoutValidator", new CheckoutValidator());
  }

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  private static Purchase bill() {
    Purchase bill = new Purchase();
    bill.setId("bill-1");
    bill.setShopId("shop-1");
    bill.setUserId("user-1");
    bill.setStatus(PurchaseStatus.CREATED);
    bill.setDocumentType(DocumentType.SALE);
    bill.setBillingMode(BillingMode.REGULAR);
    return bill;
  }

  private static PurchaseItem menuLine(String price, int qty, String halfGst, Boolean includes) {
    PurchaseItem item = new PurchaseItem();
    item.setLineRef("menu-line");
    item.setSellMode("menu");
    item.setName("Cold Coffee");
    item.setPriceToRetail(bd(price));
    item.setMaximumRetailPrice(bd(price));
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setBaseQuantity(qty);
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    item.setPriceIncludesGst(includes);
    return item;
  }

  private Purchase total(PurchaseItem item) {
    Purchase bill = bill();
    checkoutService.applyCartTotals(bill, new ArrayList<>(List.of(item)), BillingMode.REGULAR);
    return bill;
  }

  @Test
  void inclusiveMenuPriceIsWhatTheCustomerPays() {
    Purchase bill = total(menuLine("120", 2, "2.5", true));
    assertMoney("228.57", bill.getSubTotal());
    // 5.71 + 5.71: each head rounds once, as it does for every line sold at MRP.
    assertMoney("11.42", bill.getTaxTotal());
    assertMoney("240", bill.getGrandTotal());
  }

  @Test
  void exclusiveMenuPriceAddsGstOnTop() {
    Purchase bill = total(menuLine("120", 2, "2.5", false));
    assertMoney("240.00", bill.getSubTotal());
    assertMoney("12.00", bill.getTaxTotal());
    assertMoney("252", bill.getGrandTotal());
  }

  @Test
  void aLineWithoutTheFlagIsBilledAsItAlwaysWas() {
    Purchase bill = total(menuLine("120", 2, "2.5", null));
    assertMoney("228.57", bill.getSubTotal());
    assertMoney("240", bill.getGrandTotal());
  }

  @Test
  void inclusiveLineOfThreeAt33p33DoesNotDriftOffTheMenuPrice() {
    Purchase bill = total(menuLine("33.33", 3, "2.5", true));
    assertMoney("100", bill.getGrandTotal());
  }

  @Test
  void eighteenPercentInclusiveAndExclusive() {
    assertMoney("118", total(menuLine("118", 1, "9", true)).getGrandTotal());
    assertMoney("118", total(menuLine("100", 1, "9", false)).getGrandTotal());
  }

  @Test
  void aLineDiscountAppliesToTheInclusiveLineTotal() {
    PurchaseItem item = menuLine("120", 2, "2.5", true);
    item.setSaleAdditionalDiscount(bd("10"));
    // 240 less 10% = 216 paid, GST inside it.
    assertMoney("216", total(item).getGrandTotal());
  }
}
