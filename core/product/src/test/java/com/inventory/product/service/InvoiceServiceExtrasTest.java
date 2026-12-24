package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.service.DocumentService;
import com.inventory.product.branding.ShopBrandingService;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** A saved sale of a dish with extras reaches the printer with the extras' names on its line. */
class InvoiceServiceExtrasTest {

  private static final String SHOP = "shop-1";

  private final DocumentService documentService = mock(DocumentService.class);
  private final PurchaseRepository purchases = mock(PurchaseRepository.class);

  private GenerateInvoiceRequest print(PurchaseItem... lines) {
    Purchase purchase = new Purchase();
    purchase.setId("p-1");
    purchase.setShopId(SHOP);
    purchase.setInvoiceNo("INV-1");
    purchase.setItems(List.of(lines));
    when(purchases.findById("p-1")).thenReturn(Optional.of(purchase));
    ShopRepository shops = mock(ShopRepository.class);
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    InvoiceSettingsService settings = mock(InvoiceSettingsService.class);
    when(settings.getOrDefaultForShop(SHOP)).thenReturn(InvoiceSettingsDefaults.unsavedDefaults(SHOP));
    when(settings.fieldsForMode(any(), any())).thenReturn(InvoiceSettingsDefaults.regularFields());
    when(documentService.generateInvoice(any())).thenReturn(new byte[] {1});

    InvoiceService invoices = new InvoiceService();
    ReflectionTestUtils.setField(invoices, "purchaseRepository", purchases);
    ReflectionTestUtils.setField(invoices, "shopRepository", shops);
    ReflectionTestUtils.setField(invoices, "documentService", documentService);
    ReflectionTestUtils.setField(invoices, "invoiceSettingsService", settings);
    ReflectionTestUtils.setField(invoices, "shopBrandingService", mock(ShopBrandingService.class));
    ReflectionTestUtils.setField(invoices, "documentLots", mock(DocumentLots.class));

    invoices.generateInvoicePdf("p-1", SHOP, "NORMAL");

    ArgumentCaptor<GenerateInvoiceRequest> sent = ArgumentCaptor.forClass(GenerateInvoiceRequest.class);
    verify(documentService).generateInvoice(sent.capture());
    return sent.getValue();
  }

  private static PurchaseItem dish(List<PurchaseItem.Extra> extras) {
    PurchaseItem item = new PurchaseItem();
    item.setName("Pizza");
    item.setQuantity(new BigDecimal("1"));
    item.setPriceToRetail(new BigDecimal("140"));
    item.setTotalAmount(new BigDecimal("140"));
    item.setExtras(extras);
    return item;
  }

  @Test
  void savedPurchaseToInvoiceItemExtras() {
    GenerateInvoiceRequest request =
        print(
            dish(
                List.of(
                    new PurchaseItem.Extra("crust", "Crust", "thin", "Thin crust", BigDecimal.ZERO),
                    new PurchaseItem.Extra("top", "Toppings", "paneer", "Paneer", new BigDecimal("40")))));

    assertEquals(List.of("Thin crust", "Paneer"), request.getItems().get(0).getExtras());
    assertEquals(new BigDecimal("140"), request.getItems().get(0).getTotalAmount());
  }

  @Test
  void aLineWithoutExtrasLeavesTheInvoiceLineUntouched() {
    assertNull(print(dish(null)).getItems().get(0).getExtras());
  }
}
