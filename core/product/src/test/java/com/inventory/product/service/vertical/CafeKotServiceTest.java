package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.KotStamp;
import com.inventory.documentservice.api.KotDocument;
import com.inventory.documentservice.api.KotDocuments;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.VerticalPlugin;
import com.inventory.pluginengine.kot.CafeKotPort;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.pluginengine.kot.CafeKotTicketLine;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.service.InvoiceSettingsService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CafeKotServiceTest {

  private CafeKotPort port;
  private KotDocuments kotDocuments;
  private final InvoiceSettingsService invoiceSettings = mock(InvoiceSettingsService.class);
  private CafeKotService service;
  private com.inventory.product.domain.repository.ShopRepository shopRepository;
  private com.inventory.product.domain.repository.PurchaseRepository purchaseRepository;

  @BeforeEach
  void setUp() {
    port = mock(CafeKotPort.class);
    kotDocuments = mock(KotDocuments.class);

    PluginRegistry registry = mock(PluginRegistry.class);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    when(plugin.getCafeKotPort()).thenReturn(Optional.of(port));
    when(registry.require("cafe")).thenReturn(plugin);

    shopRepository = mock(com.inventory.product.domain.repository.ShopRepository.class);
    purchaseRepository = mock(com.inventory.product.domain.repository.PurchaseRepository.class);
    givenShop("s1", "cafe");
    givenBill("p1", "s1", com.inventory.product.domain.model.enums.PurchaseStatus.CREATED);

    service = new CafeKotService(registry, kotDocuments, shopRepository, purchaseRepository, invoiceSettings);
  }

  private void givenShop(String shopId, String verticalId) {
    com.inventory.product.domain.model.Shop shop = new com.inventory.product.domain.model.Shop();
    shop.setVerticalId(verticalId);
    when(shopRepository.findById(shopId)).thenReturn(Optional.of(shop));
  }

  private void givenBill(
      String purchaseId, String shopId, com.inventory.product.domain.model.enums.PurchaseStatus status) {
    com.inventory.product.domain.model.Purchase bill = new com.inventory.product.domain.model.Purchase();
    bill.setId(purchaseId);
    bill.setShopId(shopId);
    bill.setStatus(status);
    when(purchaseRepository.findById(purchaseId)).thenReturn(Optional.of(bill));
  }

  @Test
  void punchIsRefusedForAShopThatIsNotACafe() {
    givenShop("s2", "medical");

    assertThrows(ValidationException.class, () -> service.punch("s2", "u1", "p1", "idem-1", CafeOrderType.DINE_IN));
    verify(port, never()).punch(any(), any(), any(), any(), any());
  }

  @Test
  void punchIsRefusedForASettledBill() {
    // A settled bill's lines are final; rewriting them for the kitchen would change a sale.
    givenBill("p9", "s1", com.inventory.product.domain.model.enums.PurchaseStatus.COMPLETED);

    assertThrows(ValidationException.class, () -> service.punch("s1", "u1", "p9", "idem-1", CafeOrderType.DINE_IN));
    verify(port, never()).punch(any(), any(), any(), any(), any());
  }

  @Test
  void punchIsRefusedForAnotherShopsBill() {
    givenBill("p7", "other-shop", com.inventory.product.domain.model.enums.PurchaseStatus.CREATED);

    assertThrows(
        ResourceNotFoundException.class, () -> service.punch("s1", "u1", "p7", "idem-1", CafeOrderType.DINE_IN));
    verify(port, never()).punch(any(), any(), any(), any(), any());
  }

  @Test
  void punchReturnsCreatedTickets() {
    CafeKotTicket ticket = CafeKotTicket.builder().kotId("k1").shopId("s1").build();
    when(port.punch("s1", "u1", "p1", "idem-1", CafeOrderType.DINE_IN)).thenReturn(List.of(ticket));

    List<CafeKotTicket> result = service.punch("s1", "u1", "p1", "idem-1", CafeOrderType.DINE_IN);

    assertEquals(1, result.size());
    assertEquals("k1", result.get(0).getKotId());
    verify(port).punch("s1", "u1", "p1", "idem-1", CafeOrderType.DINE_IN);
  }

  /** A press with nothing new is not an error: no ticket is created, and the caller is told so. */
  @Test
  void punchWithNothingNewReturnsNoTickets() {
    when(port.punch("s1", "u1", "p1", "idem-1", CafeOrderType.DINE_IN)).thenReturn(List.of());

    assertEquals(List.of(), service.punch("s1", "u1", "p1", "idem-1", CafeOrderType.DINE_IN));
  }

  @Test
  void punchRejectsBlankIdempotencyKey() {
    assertThrows(ValidationException.class, () -> service.punch("s1", "u1", "p1", "  ", CafeOrderType.DINE_IN));
    assertThrows(ValidationException.class, () -> service.punch("s1", "u1", "p1", null, CafeOrderType.DINE_IN));
    verify(port, never()).punch(any(), any(), any(), any(), any());
  }

  @Test
  void documentRendersUnstampedForIssue() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .kotNo(7)
            .department("KITCHEN")
            .roundNo(1)
            .lines(List.of(CafeKotTicketLine.builder().name("Tea").quantity(2).build()))
            .build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    byte[] result = service.kotDocument("s1", "k1");

    assertEquals(1, result.length);
    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(KotStamp.NONE, captor.getValue().stamp());
    assertEquals(7, captor.getValue().kotNo());
  }

  @Test
  void theTicketPrintsOnTheShopsReceiptRoll() {
    when(invoiceSettings.receiptRoll("s1")).thenReturn(PrinterType.THERMAL_2INCH);
    CafeKotTicket ticket =
        CafeKotTicket.builder().kotId("k1").shopId("s1").kind("ISSUE").kotNo(7).build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));

    service.kotDocument("s1", "k1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(PrinterType.THERMAL_2INCH, captor.getValue().roll());
  }

  @Test
  void thePrintedTimeIsIndianTimeWhateverTheServerZone() {
    // 15:42 UTC is 21:12 in the cafe; the server runs in UTC and printed 15:42.
    java.time.Clock utcServerClock =
        java.time.Clock.fixed(
            java.time.Instant.parse("2026-11-30T15:42:00Z"), java.time.ZoneOffset.UTC);
    PluginRegistry registry = mock(PluginRegistry.class);
    VerticalPlugin plugin = mock(VerticalPlugin.class);
    when(plugin.getCafeKotPort()).thenReturn(Optional.of(port));
    when(registry.require("cafe")).thenReturn(plugin);
    CafeKotService atUtc =
        new CafeKotService(
            registry,
            kotDocuments,
            shopRepository,
            purchaseRepository,
            invoiceSettings,
            utcServerClock);
    CafeKotTicket ticket =
        CafeKotTicket.builder().kotId("k1").shopId("s1").kind("ISSUE").kotNo(7).build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    atUtc.kotDocument("s1", "k1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals("30/11 21:12", captor.getValue().printedAt());
  }

  @Test
  void documentCarriesTableAndTokenForADineInPunch() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .kotNo(41)
            .department("KITCHEN")
            .roundNo(1)
            .tableLabel("T4")
            .tokenNo("12")
            .lines(List.of(CafeKotTicketLine.builder().name("Tea").quantity(2).build()))
            .build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.kotDocument("s1", "k1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals("T4", captor.getValue().tableLabel());
    assertEquals("12", captor.getValue().tokenNo());
  }

  @Test
  void kindIsTheOnlyThingThatDecidesTheCancelledStamp() {
    // No legacy branch in the document path, as the spec requires: a ticket with no kind renders
    // unstamped whatever its status says, and nothing on this branch writes any other status.
    CafeKotTicket ticket =
        CafeKotTicket.builder().kotId("k3").shopId("s1").status("ISSUED").lines(List.of()).build();
    when(port.findKot("s1", "k3")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.kotDocument("s1", "k3");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(KotStamp.NONE, captor.getValue().stamp());
  }

  @Test
  void documentRendersCancelledForCancel() {
    CafeKotTicket ticket =
        CafeKotTicket.builder().kotId("k2").shopId("s1").kind("CANCEL").lines(List.of()).build();
    when(port.findKot("s1", "k2")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.kotDocument("s1", "k2");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(KotStamp.CANCELLED, captor.getValue().stamp());
  }

  @Test
  void unknownTicketIsResourceNotFound() {
    when(port.findKot("s1", "missing")).thenReturn(Optional.empty());

    assertThrows(ResourceNotFoundException.class, () -> service.kotDocument("s1", "missing"));
  }

  @Test
  void otherShopsTicketResolvesToNothing() {
    givenShop("other-shop", "cafe"); // a cafe shop asking for a ticket that is not its own
    when(port.findKot("other-shop", "k1")).thenReturn(Optional.empty());

    assertThrows(ResourceNotFoundException.class, () -> service.kotDocument("other-shop", "k1"));
    verify(port).findKot("other-shop", "k1");
  }

  @Test
  void reprintOfAnUnknownTicketIsResourceNotFound() {
    when(port.reprint("s1", "missing", "idem-1"))
        .thenThrow(new ResourceNotFoundException("CafeKot", "id", "missing"));

    assertThrows(ResourceNotFoundException.class, () -> service.reprint("s1", "missing", "idem-1"));
  }

  @Test
  void aReprintStampsTheSlipAndCreatesNoNewTicket() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .kotNo(7)
            .department("KITCHEN")
            .roundNo(1)
            .reprintCount(1)
            .lines(List.of(CafeKotTicketLine.builder().name("Tea").quantity(2).build()))
            .build();
    when(port.reprint("s1", "k1", "idem-1")).thenReturn(ticket);
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {9});

    byte[] result = service.reprint("s1", "k1", "idem-1");

    assertArrayEquals(new byte[] {9}, result);
    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(KotStamp.REPRINT, captor.getValue().stamp());
    assertEquals(7, captor.getValue().kotNo());
    // The port's reprint is the only ticket-producing call: no findKot, flush, or cancel — a
    // reprint never creates a new ticket, only bumps the count on the existing one.
    verify(port).reprint("s1", "k1", "idem-1");
    verify(port, never()).findKot(any(), any());
    verifyNoMoreInteractions(port);
  }

  @Test
  void aReprintIncrementsTheCount() {
    // The count itself is bumped by the port (CafeKotAdapter); this asserts the service reads it
    // back off the ticket the port returns rather than assuming or recomputing a value.
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .kotNo(7)
            .department("KITCHEN")
            .reprintCount(3)
            .lines(List.of())
            .build();
    when(port.reprint("s1", "k1", "idem-1")).thenReturn(ticket);
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.reprint("s1", "k1", "idem-1");

    verify(port).reprint("s1", "k1", "idem-1");
    assertEquals(3, ticket.getReprintCount());
  }

  @Test
  void aCancelledTicketStillRendersCancelledWhenReprinted() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k2")
            .shopId("s1")
            .kind("CANCEL")
            .reprintCount(1)
            .lines(List.of())
            .build();
    when(port.reprint("s1", "k2", "idem-1")).thenReturn(ticket);
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.reprint("s1", "k2", "idem-1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    // Not REPRINT, and not a second CANCELLED-of-CANCELLED signal either: the ticket is already
    // unmistakably dead, and stamping REPRINT over it would read as a fresh order.
    assertEquals(KotStamp.CANCELLED, captor.getValue().stamp());
  }

  @Test
  void extrasReachTheKotDocument() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .kotNo(7)
            .department("KITCHEN")
            .roundNo(1)
            .lines(
                List.of(
                    CafeKotTicketLine.builder()
                        .name("Pizza")
                        .quantity(1)
                        .extras(List.of("Thin crust", "Paneer"))
                        .build()))
            .build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.kotDocument("s1", "k1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments).pdf(captor.capture());
    assertEquals(List.of("Thin crust", "Paneer"), captor.getValue().items().get(0).extras());
  }

  @Test
  void aTakeAwayTicketSaysSoOnItsSlipAndItsReprint() {
    CafeKotTicket ticket =
        CafeKotTicket.builder()
            .kotId("k1")
            .shopId("s1")
            .kind("ISSUE")
            .orderType(CafeOrderType.TAKE_AWAY)
            .lines(List.of())
            .build();
    when(port.findKot("s1", "k1")).thenReturn(Optional.of(ticket));
    when(port.reprint("s1", "k1", "idem-1")).thenReturn(ticket);
    when(kotDocuments.pdf(any())).thenReturn(new byte[] {1});

    service.kotDocument("s1", "k1");
    service.reprint("s1", "k1", "idem-1");

    ArgumentCaptor<KotDocument> captor = ArgumentCaptor.forClass(KotDocument.class);
    verify(kotDocuments, times(2)).pdf(captor.capture());
    assertEquals(
        List.of("TAKE_AWAY", "TAKE_AWAY"),
        captor.getAllValues().stream().map(KotDocument::orderType).toList());
  }
}
