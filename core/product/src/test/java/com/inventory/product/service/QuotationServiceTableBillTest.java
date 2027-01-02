package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.domain.model.DocumentTypes;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.vertical.CafeStockHoldService;
import com.inventory.product.service.vertical.CafeTableSessionEnd;
import com.inventory.product.service.vertical.QuotationCreateOrchestrator;
import com.inventory.user.service.CustomerService;
import com.mongodb.client.result.UpdateResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * A cafe table bill belongs to the shop, not to the cashier who happened to press the first KOT:
 * the next shift must be able to open, add to, settle and cancel it. Every other bill stays with
 * its user.
 */
class QuotationServiceTableBillTest {

  private PurchaseRepository purchases;
  private PurchaseMapper mapper;
  private QuotationCreateOrchestrator tokens;
  private MongoTemplate template;
  private QuotationService service;

  @BeforeEach
  void setUp() {
    purchases = mock(PurchaseRepository.class);
    mapper = mock(PurchaseMapper.class);
    tokens = mock(QuotationCreateOrchestrator.class);
    template = mock(MongoTemplate.class);
    cancelWriteMatches(1);
    service =
        new QuotationService(
            purchases, template, mapper, mock(CustomerService.class), tokens, mock(MetricsWrapper.class),
            mock(CafeStockHoldService.class));
  }

  private static Purchase bill(String id, String owner, String shop, String tableGroupId) {
    Purchase p = new Purchase();
    p.setId(id);
    p.setUserId(owner);
    p.setShopId(shop);
    p.setStatus(PurchaseStatus.CREATED);
    p.setCafeTableGroupId(tableGroupId);
    p.setTokenNo("1");
    return p;
  }

  @Test
  void helperSaysTableBillsAreOpenToAnyUserAndOthersToTheirOwnerOnly() {
    Purchase table = bill("p1", "alice", "s1", "g1");
    Purchase plain = bill("p2", "alice", "s1", null);
    assertTrue(DocumentTypes.isOpenToUser(table, "bob"));
    assertTrue(DocumentTypes.isOpenToUser(plain, "alice"));
    assertFalse(DocumentTypes.isOpenToUser(plain, "bob"));
    assertFalse(DocumentTypes.isOpenToUser(plain, null));
  }

  @Test
  void anotherUserSeesTheShopsTableBillsButNotOthersOrdinaryBills() {
    Purchase mine = bill("p1", "bob", "s1", null);
    Purchase tableBill = bill("p2", "alice", "s1", "g1");
    when(purchases.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc("bob", "s1", PurchaseStatus.CREATED))
        .thenReturn(List.of(mine));
    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull("s1", PurchaseStatus.CREATED))
        .thenReturn(List.of(tableBill));
    var ids = service.listOpenQuotations("bob", "s1").getQuotations().stream().map(q -> q.getPurchaseId()).toList();
    assertEquals(List.of("p1", "p2"), ids.stream().sorted().toList());
  }

  @Test
  void aMissingTokenIsWrittenAloneSoAnItemAddedMeanwhileStays() {
    Purchase tokenless = bill("p1", "bob", "s1", "g1");
    tokenless.setTokenNo(null);
    openBillsOfBob(PurchaseStatus.CREATED, List.of(tokenless));
    when(tokens.ensureQuotationToken(any(), any())).thenReturn(Optional.of("7"));

    assertEquals("7", service.listOpenQuotations("bob", "s1").getQuotations().get(0).getTokenNo());

    verify(purchases, never()).save(any());
    ArgumentCaptor<Update> change = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), change.capture(), eq(Purchase.class));
    assertEquals(
        new Document("$set", new Document("tokenNo", "7")), change.getValue().getUpdateObject());
  }

  @Test
  void anotherUserCanOpenAndCancelATableBillButNotAnOrdinaryOne() {
    when(purchases.findById("t")).thenReturn(Optional.of(bill("t", "alice", "s1", "g1")));
    when(purchases.findById("o")).thenReturn(Optional.of(bill("o", "alice", "s1", null)));
    service.resolveTargetCart(cart("t"), "bob", "s1");
    assertThrows(ValidationException.class, () -> service.resolveTargetCart(cart("o"), "bob", "s1"));
    assertThrows(ValidationException.class, () -> service.getQuotation("o", "bob", "s1"));
    when(purchases.findByIdAndShopId("t", "s1")).thenReturn(Optional.of(bill("t", "alice", "s1", "g1")));
    service.cancelQuotation("t", "bob", "s1");
    verify(template).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void aPaidTableBillCanStillBeReadButNotWrittenAndAPaidPlainBillCannot() {
    Purchase paidTable = bill("t", "alice", "s1", "g1");
    paidTable.setStatus(PurchaseStatus.COMPLETED);
    Purchase paidPlain = bill("o", "bob", "s1", null);
    paidPlain.setStatus(PurchaseStatus.COMPLETED);
    when(purchases.findById("t")).thenReturn(Optional.of(paidTable));
    when(purchases.findById("o")).thenReturn(Optional.of(paidPlain));

    // The paid table stays taken until Free table: its panel shows what the guest paid for.
    assertDoesNotThrow(() -> service.getQuotation("t", "bob", "s1"));
    verify(mapper).toAddToCartResponse(paidTable);
    ValidationException plain =
        assertThrows(ValidationException.class, () -> service.getQuotation("o", "bob", "s1"));
    assertTrue(plain.getMessage().contains("not open"));
    // Adding to it is still refused.
    assertThrows(ValidationException.class, () -> service.resolveTargetCart(cart("t"), "bob", "s1"));
  }

  @Test
  void aTableBillOfAnotherShopStaysClosed() {
    when(purchases.findById("t")).thenReturn(Optional.of(bill("t", "alice", "s2", "g1")));
    assertThrows(ValidationException.class, () -> service.resolveTargetCart(cart("t"), "bob", "s1"));
  }

  @Test
  void tableBillsDoNotCountTowardThirty() {
    List<Purchase> open = new ArrayList<>();
    for (int i = 0; i < 29; i++) {
      open.add(bill("p" + i, "bob", "s1", null));
    }
    for (int i = 0; i < 5; i++) {
      open.add(bill("t" + i, "bob", "s1", "g" + i));
    }
    openBillsOfBob(PurchaseStatus.CREATED, open);
    when(mapper.toPurchaseForCart(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(bill("new", "bob", "s1", null));
    when(tokens.allocateTokenForNewQuotation(any(), any())).thenReturn(Optional.empty());
    when(purchases.save(any(Purchase.class))).thenAnswer(i -> i.getArgument(0));
    CreateQuotationRequest request = new CreateQuotationRequest();
    request.setBusinessType("cafe");

    service.createQuotation(request, "bob", "s1");
    verify(purchases).save(any(Purchase.class));

    open.add(bill("p29", "bob", "s1", null));
    assertThrows(ValidationException.class, () -> service.createQuotation(request, "bob", "s1"));
  }

  @Test
  void addWithoutBillIdNeverPicksATableBill() {
    Purchase table = bill("t", "bob", "s1", "g1");
    Purchase plain = bill("p", "bob", "s1", null);
    openBillsOfBob(PurchaseStatus.CREATED, List.of(table, plain));
    assertEquals(plain, service.resolveTargetCart(new AddToCartRequest(), "bob", "s1"));

    openBillsOfBob(PurchaseStatus.CREATED, List.of(table));
    assertNull(service.resolveTargetCart(new AddToCartRequest(), "bob", "s1"));
  }

  @Test
  void legacyCartSkipsTableBillsOnlyWhenAsked() {
    openBillsOfBob(PurchaseStatus.PENDING, List.of(bill("t-pending", "bob", "s1", "g1")));
    openBillsOfBob(
        PurchaseStatus.CREATED, List.of(bill("t", "bob", "s1", "g2"), bill("p", "bob", "s1", null)));
    when(mapper.toAddToCartResponse(any()))
        .thenAnswer(
            i -> {
              AddToCartResponse r = new AddToCartResponse();
              r.setPurchaseId(i.<Purchase>getArgument(0).getId());
              return r;
            });

    assertEquals(
        "t-pending", service.findLegacyActiveCart("bob", "s1", false).orElseThrow().getPurchaseId());
    assertEquals("p", service.findLegacyActiveCart("bob", "s1", true).orElseThrow().getPurchaseId());
  }

  @Test
  void listMarksTableBills() {
    openBillsOfBob(
        PurchaseStatus.CREATED, List.of(bill("t", "bob", "s1", "g1"), bill("p", "bob", "s1", null)));

    assertEquals(
        List.of(true, false),
        service.listOpenQuotations("bob", "s1").getQuotations().stream().map(q -> q.isTableBill()).toList());
  }

  private void openBillsOfBob(PurchaseStatus status, List<Purchase> bills) {
    when(purchases.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc("bob", "s1", status)).thenReturn(bills);
  }

  private static AddToCartRequest cart(String purchaseId) {
    AddToCartRequest r = new AddToCartRequest();
    r.setPurchaseId(purchaseId);
    return r;
  }

  @Test
  void cancellingATableBillIsCheckedFirstAndEndsItsSession() {
    CafeTableSessionEnd sessionEnd = mock(CafeTableSessionEnd.class);
    ReflectionTestUtils.setField(service, "cafeSessionEnd", sessionEnd);
    Purchase bill = bill("t", "alice", "s1", "g1");
    when(purchases.findByIdAndShopId("t", "s1")).thenReturn(Optional.of(bill));
    doThrow(new ValidationException("waiting")).doNothing().when(sessionEnd).assertCanCancel(bill);

    assertThrows(ValidationException.class, () -> service.cancelQuotation("t", "bob", "s1"));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
    verify(sessionEnd, never()).end(any(), any(), any());

    service.cancelQuotation("t", "bob", "s1");
    InOrder order = inOrder(template, sessionEnd);
    order.verify(template).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
    order.verify(sessionEnd).end(bill, "CANCELLED", "bob");
  }

  @Test
  void aBillThatChangedSinceItWasReadIsNotCancelled() {
    CafeTableSessionEnd sessionEnd = mock(CafeTableSessionEnd.class);
    ReflectionTestUtils.setField(service, "cafeSessionEnd", sessionEnd);
    Purchase bill = bill("t", "alice", "s1", "g1");
    bill.setUpdatedAt(Instant.parse("2026-12-29T10:00:00Z"));
    bill.setItems(new ArrayList<>(List.of(new PurchaseItem())));
    when(purchases.findByIdAndShopId("t", "s1")).thenReturn(Optional.of(bill));
    cancelWriteMatches(0);

    assertEquals(
        "This bill changed while it was being cancelled. Reload it and try again.",
        assertThrows(ValidationException.class, () -> service.cancelQuotation("t", "bob", "s1")).getMessage());

    ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
    verify(template).updateFirst(which.capture(), any(Update.class), eq(Purchase.class));
    assertEquals(
        new Document("_id", "t")
            .append("shopId", "s1")
            .append("status", PurchaseStatus.CREATED)
            .append("updatedAt", bill.getUpdatedAt())
            .append("items.1", new Document("$exists", false)),
        which.getValue().getQueryObject());
    verify(purchases, never()).save(any());
    verify(sessionEnd, never()).end(any(), any(), any());
  }

  private void cancelWriteMatches(long count) {
    when(template.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenReturn(UpdateResult.acknowledged(count, count, null));
  }
}
