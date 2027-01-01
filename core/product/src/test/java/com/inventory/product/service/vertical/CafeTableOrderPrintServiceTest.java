package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.PdfDocuments;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.service.InvoiceService;
import com.inventory.product.service.InvoiceSettingsService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class CafeTableOrderPrintServiceTest {

  private static final String SHOP = "shop-1";
  private static final byte[] TICKET = {1};
  private static final byte[] STAMPED = {2};
  private static final byte[] BILL = {3};
  private static final byte[] JOINED = {9};

  private final CafeTableOrderRepository orders = mock(CafeTableOrderRepository.class);
  private final PurchaseRepository purchases = mock(PurchaseRepository.class);
  private final CafeKotService kot = mock(CafeKotService.class);
  private final InvoiceService invoices = mock(InvoiceService.class);
  private final InvoiceSettingsService invoiceSettings = mock(InvoiceSettingsService.class);
  private final PdfDocuments pdfs = mock(PdfDocuments.class);
  private final MongoTemplate template = mock(MongoTemplate.class);
  private final CafeTableOrderPrintService service =
      new CafeTableOrderPrintService(orders, purchases, kot, invoices, invoiceSettings, pdfs, template);

  private CafeTableOrder order;
  private Purchase bill;

  @BeforeEach
  void setUp() {
    order = new CafeTableOrder();
    order.setId("o1");
    order.setShopId(SHOP);
    order.setStatus(CafeTableOrderStatus.SENT);
    order.setPunchId("p1");
    order.setPurchaseId("own-1");
    order.setOwnBillId("own-1");
    when(orders.findByIdAndShopId("o1", SHOP)).thenReturn(Optional.of(order));
    bill = new Purchase();
    bill.setId("own-1");
    bill.setShopId(SHOP);
    bill.setStatus(PurchaseStatus.COMPLETED);
    CafeKotPunch other = new CafeKotPunch();
    other.setIdempotencyKey("qr-other");
    other.setKotIds(List.of("k-other"));
    CafeKotPunch mine = new CafeKotPunch();
    mine.setIdempotencyKey("qr-p1");
    mine.setKotIds(List.of("k1"));
    bill.setCafeKotPunches(List.of(other, mine));
    when(purchases.findById("own-1")).thenReturn(Optional.of(bill));
    when(kot.kotDocument(SHOP, "k1")).thenReturn(TICKET);
    when(kot.reprint(eq(SHOP), eq("k1"), anyString())).thenReturn(STAMPED);
    when(invoiceSettings.receiptRoll(SHOP)).thenReturn(PrinterType.THERMAL_3INCH);
    when(invoices.generateInvoicePdf("own-1", SHOP, "THERMAL_3INCH")).thenReturn(BILL);
    when(pdfs.join(any())).thenReturn(JOINED);
  }

  @Test
  void theFirstPrintIsTheOrdersTicketsThenItsBillOnTheRoll() {
    assertArrayEquals(JOINED, service.print(SHOP, "o1", true, null));

    verify(pdfs).join(List.of(TICKET, BILL));
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(CafeTableOrder.class));
  }

  @Test
  void theBillFollowsATwoInchShopsRoll() {
    byte[] narrowBill = {4};
    when(invoiceSettings.receiptRoll(SHOP)).thenReturn(PrinterType.THERMAL_2INCH);
    when(invoices.generateInvoicePdf("own-1", SHOP, "THERMAL_2INCH")).thenReturn(narrowBill);

    assertEquals(List.of(TICKET, narrowBill), service.parts(SHOP, "o1", true, null));
  }

  @Test
  void aTicketThatMayHavePrintedSaysReprint() {
    order.setKotPrintedAt(Instant.now());

    assertArrayEquals(STAMPED, service.print(SHOP, "o1", false, null));

    verify(kot, never()).kotDocument(anyString(), anyString());
  }

  @Test
  void anUnfinishedBillIsLeftOutSoTheKitchenStillGetsItsTicket() {
    bill.setStatus(PurchaseStatus.PENDING);

    assertArrayEquals(TICKET, service.print(SHOP, "o1", true, null));

    verify(invoices, never()).generateInvoicePdf(anyString(), anyString(), anyString());
  }

  @Test
  void aSharedBillIsNeverPrintedWithATicket() {
    order.setOwnBillId(null);

    assertArrayEquals(TICKET, service.print(SHOP, "o1", true, null));
  }

  @Test
  void thePartsComeSeparatelyForAPrinterThatTakesOneSizeAtATime() {
    assertEquals(List.of(TICKET, BILL), service.parts(SHOP, "o1", true, null));

    verify(pdfs, never()).join(any());
  }

  @Test
  void aReprintSaysSoEvenWhenAnOlderScreenDidTheFirstPrint() {
    assertArrayEquals(STAMPED, service.print(SHOP, "o1", false, true));
  }

  @Test
  void aTicketThePrinterNeverGotIsNotStampedTheSecondTime() {
    order.setKotPrintedAt(Instant.now());

    assertArrayEquals(TICKET, service.print(SHOP, "o1", false, false));

    verify(kot, never()).reprint(anyString(), anyString(), anyString());
  }

  @Test
  void anOrderNotYetSentHasNothingToPrint() {
    order.setStatus(CafeTableOrderStatus.READY);

    assertThrows(ValidationException.class, () -> service.print(SHOP, "o1", true, null));
  }
}
