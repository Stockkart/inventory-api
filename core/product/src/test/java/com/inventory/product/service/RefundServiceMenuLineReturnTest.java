package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Refund;
import com.inventory.product.domain.model.RefundItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.RefundRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.RefundMapper;
import com.inventory.product.rest.dto.request.RefundRequest;
import com.inventory.product.service.vertical.ShopCapabilityService;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.validation.CheckoutValidator;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * A cooked dish (a menu line, no stock lot) is returned through {@link RefundService#processRefund}
 * like any other line: the credit note and the GST reversal happen, and nothing is restocked. A
 * stock line on the same bill still goes back to its lot.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RefundServiceMenuLineReturnTest {

  private static final String SHOP = "shop-1";
  private static final String LOT = "lot-1";
  private static final String SALE = "sale-1";

  @Mock private PurchaseRepository purchaseRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private RefundRepository refundRepository;
  @Mock private CheckoutValidator checkoutValidator;
  @Mock private RefundMapper refundMapper;
  @Mock private InvoiceSequenceService invoiceSequenceService;
  @Mock private ShopCapabilityService shopCapabilityService;
  @Mock private ShopRepository shopRepository;
  @Mock private HttpServletRequest httpRequest;
  @Mock private LoyaltyBillService loyaltyBillService;
  @InjectMocks private RefundService refundService;

  private final List<Refund> saved = new ArrayList<>();

  @BeforeEach
  void setUp() {
    saved.clear();
    when(httpRequest.getAttribute("shopId")).thenReturn(SHOP);
    when(httpRequest.getAttribute("userId")).thenReturn("user-1");
    when(invoiceSequenceService.getNextCreditNoteNo(anyString())).thenReturn("CN-1");
    when(shopRepository.findById(SHOP)).thenReturn(Optional.empty());
    when(refundRepository.findByPurchaseIdOrderByCreatedAtDesc(SALE)).thenAnswer(i -> saved);
    when(refundRepository.save(any(Refund.class)))
        .thenAnswer(
            i -> {
              Refund refund = i.getArgument(0);
              saved.add(refund);
              return refund;
            });
    Inventory inventory = new Inventory();
    inventory.setId(LOT);
    inventory.setShopId(SHOP);
    inventory.setCurrentBaseCount(0);
    inventory.setSoldBaseCount(1000);
    when(inventoryRepository.findById(LOT)).thenReturn(Optional.of(inventory));
  }

  @Test
  void loyaltyIsToldTheBillIsFullyReturnedOnlyWhenEveryUnitIsBack() {
    sale(List.of(dish(4)));

    refund(row("menu:m1", 2));
    verify(loyaltyBillService).takeBack(any(), any(), any(), any(), org.mockito.ArgumentMatchers.eq(false), any());

    refund(row("menu:m1", 2));
    verify(loyaltyBillService).takeBack(any(), any(), any(), any(), org.mockito.ArgumentMatchers.eq(true), any());
  }

  @Test
  void aCookedDishReturnReversesItsGstAndRestocksNothing() {
    sale(List.of(dish(3)));

    Refund refund = refund(row("menu:m1", 1));

    RefundItem line = refund.getRefundedItems().get(0);
    assertNull(line.getInventoryId());
    assertEquals("menu:m1", line.getSellableRef());
    assertMoney("2.50", refund.getCgstAmount());
    assertMoney("2.50", refund.getSgstAmount());
    assertMoney("105", refund.getRefundAmount());
    verify(inventoryRepository, never()).save(any(Inventory.class));
  }

  /** The note restates the sale, so the extras the dish was sold with print under it. */
  @Test
  void creditNoteLineCarriesTheLinesExtras() {
    PurchaseItem pizza = dish(1);
    pizza.setExtras(
        List.of(
            new PurchaseItem.Extra("crust", "Crust", "thin", "Thin crust", BigDecimal.ZERO),
            new PurchaseItem.Extra("top", "Toppings", "paneer", "Paneer", new BigDecimal("40"))));
    sale(List.of(pizza));

    Refund refund = refund(row("menu:m1", 1));

    assertEquals(List.of("Thin crust", "Paneer"), refund.getRefundedItems().get(0).getExtras());
  }

  @Test
  void aDishReturnedInPiecesCannotExceedWhatWasSold() {
    sale(List.of(dish(3)));

    refund(row("menu:m1", 2));

    assertThrows(ValidationException.class, () -> refund(row("menu:m1", 2)));
    assertEquals(1, saved.size());
  }

  @Test
  void aStockLineOnTheSameBillStillGoesBackToItsLot() {
    sale(List.of(dish(1), stockLine(2)));

    Refund refund = refund(row("menu:m1", 1), stockRow(2));

    assertEquals(2, refund.getRefundedItems().size());
    verify(inventoryRepository, times(1)).save(any(Inventory.class));
  }

  /** A menu item drawn from a stock lot: named by its ref on screen, it still goes back to the lot. */
  @Test
  void aMenuLineBackedByALotNamedByItsRefStillRestocks() {
    PurchaseItem line = stockLine(2);
    line.setSellableRef("menu:m2");
    sale(List.of(line));

    Refund refund = refund(row("menu:m2", 1));

    assertEquals(LOT, refund.getRefundedItems().get(0).getInventoryId());
    verify(inventoryRepository, times(1)).save(any(Inventory.class));
  }

  @Test
  void aRowNamingNeitherALotNorARefIsRefused() {
    sale(List.of(dish(1)));
    RefundRequest.RefundItem row = new RefundRequest.RefundItem();
    row.setQuantity(1);

    assertThrows(ValidationException.class, () -> refund(row));
  }

  @Test
  void aRefThatIsNotOnTheBillIsRefused() {
    sale(List.of(dish(1)));

    assertThrows(ValidationException.class, () -> refund(row("menu:other", 1)));
  }

  /** Two QR orders of one dish put two lines of the same sellable ref on a table's bill. */
  @Test
  void twoLinesOfOneDishFromSeparateOrdersCanEachBeReturnedInFull() {
    sale(List.of(qrDish("qr:a:0", 2), qrDish("qr:b:0", 1)));

    refund(lineRow("qr:a:0", 2));
    Refund second = refund(lineRow("qr:b:0", 1));

    assertEquals(2, saved.size());
    assertEquals("qr:b:0", second.getRefundedItems().get(0).getLineRef());
    assertMoney("105", second.getRefundAmount());
  }

  @Test
  void aLineIsStillCappedAtItsOwnQuantityWhenAnotherLineHoldsTheSameDish() {
    sale(List.of(qrDish("qr:a:0", 2), qrDish("qr:b:0", 1)));

    assertThrows(ValidationException.class, () -> refund(lineRow("qr:b:0", 2)));
    assertEquals(0, saved.size());
  }

  @Test
  void returningOneLineLeavesTheOtherLineWhole() {
    sale(List.of(qrDish("qr:a:0", 2), qrDish("qr:b:0", 1)));

    refund(lineRow("qr:a:0", 2));

    assertThrows(ValidationException.class, () -> refund(lineRow("qr:a:0", 1)));
    refund(lineRow("qr:b:0", 1));
    assertEquals(2, saved.size());
  }

  @Test
  void aLineRefThatIsNotOnTheBillIsRefused() {
    sale(List.of(qrDish("qr:a:0", 2)));

    assertThrows(ValidationException.class, () -> refund(lineRow("qr:zzz:0", 1)));
  }

  private static RefundRequest.RefundItem lineRow(String lineRef, int quantity) {
    RefundRequest.RefundItem item = row("menu:m1", quantity);
    item.setLineRef(lineRef);
    return item;
  }

  private static PurchaseItem qrDish(String lineRef, int quantity) {
    PurchaseItem item = dish(quantity);
    item.setLineRef(lineRef);
    return item;
  }

  private Refund refund(RefundRequest.RefundItem... rows) {
    RefundRequest request = new RefundRequest();
    request.setPurchaseId(SALE);
    request.setPaymentMethod("CASH");
    request.setItems(List.of(rows));
    refundService.processRefund(request, httpRequest);
    return saved.get(saved.size() - 1);
  }

  private static RefundRequest.RefundItem row(String sellableRef, int quantity) {
    RefundRequest.RefundItem item = new RefundRequest.RefundItem();
    item.setSellableRef(sellableRef);
    item.setQuantity(quantity);
    return item;
  }

  private static RefundRequest.RefundItem stockRow(int quantity) {
    RefundRequest.RefundItem item = new RefundRequest.RefundItem();
    item.setInventoryId(LOT);
    item.setQuantity(quantity);
    return item;
  }

  private void sale(List<PurchaseItem> lines) {
    Purchase sale = new Purchase();
    sale.setId(SALE);
    sale.setShopId(SHOP);
    sale.setStatus(PurchaseStatus.COMPLETED);
    sale.setBillingMode(BillingMode.REGULAR);
    sale.setItems(lines);
    when(purchaseRepository.findById(SALE)).thenReturn(Optional.of(sale));
  }

  /** A dish at 100 before GST, 2.5 + 2.5, sold with no stock lot. */
  private static PurchaseItem dish(int quantity) {
    PurchaseItem item = new PurchaseItem();
    item.setSellableRef("menu:m1");
    item.setSellMode("menu");
    item.setName("Palak Paneer");
    item.setPriceToRetail(new BigDecimal("100"));
    item.setMaximumRetailPrice(new BigDecimal("100"));
    item.setPriceIncludesGst(false);
    item.setQuantity(BigDecimal.valueOf(quantity));
    item.setBaseQuantity(quantity);
    item.setUnitFactor(1);
    item.setCgst("2.5");
    item.setSgst("2.5");
    return item;
  }

  private static PurchaseItem stockLine(int quantity) {
    PurchaseItem item = dish(quantity);
    item.setSellableRef("inventory:" + LOT);
    item.setSellMode("sku");
    item.setStockRef("inventory:" + LOT);
    item.setName("Bottled water");
    return item;
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(
        0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }
}
