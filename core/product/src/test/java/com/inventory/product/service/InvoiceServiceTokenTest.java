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
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** The token prints on a counter bill, never on a bill whose food is served at a table. */
class InvoiceServiceTokenTest {

  private static final String SHOP = "shop-1";

  private static String printedToken(String tableLabel) {
    Purchase purchase = new Purchase();
    purchase.setId("p-1");
    purchase.setShopId(SHOP);
    purchase.setInvoiceNo("INV-1");
    purchase.setItems(List.of());
    purchase.setTokenNo("12");
    purchase.setTableLabel(tableLabel);
    PurchaseRepository purchases = mock(PurchaseRepository.class);
    when(purchases.findById("p-1")).thenReturn(Optional.of(purchase));
    ShopRepository shops = mock(ShopRepository.class);
    when(shops.findById(SHOP)).thenReturn(Optional.of(new Shop()));
    InvoiceSettingsService settings = mock(InvoiceSettingsService.class);
    when(settings.getOrDefaultForShop(SHOP)).thenReturn(InvoiceSettingsDefaults.unsavedDefaults(SHOP));
    when(settings.fieldsForMode(any(), any())).thenReturn(InvoiceSettingsDefaults.regularFields());
    DocumentService documentService = mock(DocumentService.class);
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
    return sent.getValue().getTokenNo();
  }

  @Test
  void aSellBillCarriesItsToken() {
    assertEquals("12", printedToken(null));
  }

  @Test
  void aShopQrBillWithoutATableCarriesItsToken() {
    assertEquals("12", printedToken("Token 12"));
  }

  @Test
  void aDineInBillCarriesNone() {
    assertNull(printedToken("T4"));
  }
}
