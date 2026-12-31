package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.PdfDocuments;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.service.InvoiceService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Send & pay's paper as one PDF: the round's tickets, then the paid bill (cafe-dine-in-ux I9). */
class CafeRoundPrintTest {

  private static final String SHOP = "shop-1";
  private static final byte[] K1 = {1};
  private static final byte[] K2 = {2};
  private static final byte[] BILL = {3};
  private static final byte[] JOINED = {9};

  private PurchaseRepository purchases;
  private CafeKotService kot;
  private InvoiceService invoices;
  private PdfDocuments pdfs;
  private CafeRoundPrint print;
  private Purchase bill;

  @BeforeEach
  void setUp() {
    purchases = mock(PurchaseRepository.class);
    kot = mock(CafeKotService.class);
    invoices = mock(InvoiceService.class);
    pdfs = mock(PdfDocuments.class);
    print = new CafeRoundPrint(purchases, kot, invoices, pdfs);
    bill = new Purchase();
    bill.setId("p1");
    bill.setShopId(SHOP);
    bill.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("p1")).thenReturn(Optional.of(bill));
    when(kot.listKots(SHOP, "p1"))
        .thenReturn(List.of(CafeKotTicket.builder().kotId("k1").build(), CafeKotTicket.builder().kotId("k2").build()));
    when(kot.kotDocument(SHOP, "k1")).thenReturn(K1);
    when(kot.kotDocument(SHOP, "k2")).thenReturn(K2);
    when(invoices.generateInvoicePdf(any(), any(), isNull())).thenReturn(BILL);
    when(pdfs.join(any())).thenReturn(JOINED);
  }

  @Test
  void joinsTheTicketsThenThePaidBillIntoOnePdf() {
    assertArrayEquals(JOINED, print.print(SHOP, "p1", List.of("k1", "k2"), true));
    verify(pdfs).join(List.of(K1, K2, BILL));
  }

  @Test
  void leavesOutTheBillWhileItIsUnpaidAndReturnsALonePartAsIs() {
    bill.setStatus(PurchaseStatus.PENDING);
    assertArrayEquals(K1, print.print(SHOP, "p1", List.of("k1"), true));
    verify(pdfs, never()).join(any());
  }

  @Test
  void refusesAnotherBillsTicketAnotherShopsBillAndNothingToPrint() {
    assertThrows(ValidationException.class, () -> print.print(SHOP, "p1", List.of("k9"), true));
    bill.setShopId("other");
    assertThrows(ResourceNotFoundException.class, () -> print.print(SHOP, "p1", List.of("k1"), true));
    bill.setShopId(SHOP);
    assertThrows(ValidationException.class, () -> print.print(SHOP, "p1", List.of(), false));
  }
}
