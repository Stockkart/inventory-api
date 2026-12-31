package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Entitlements;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.QuotationService;
import com.inventory.product.service.QuotationService.BillCustomer;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import com.inventory.user.api.CustomerDirectory;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** What is decided; {@link CafeTableBillsIT} proves the conditional writes against MongoDB. */
class CafeTableBillsTest {

  private static final String SHOP = "shop-1";

  private final Map<String, Purchase> bills = new HashMap<>();
  private final Map<String, CafeTableGroup> saved = new HashMap<>();
  private final CafeQrSettings settings = new CafeQrSettings();
  private final CafeTable table = new CafeTable();

  private CafeTableRepository tables;
  private CafeTableGroupRepository groups;
  private PurchaseRepository purchases;
  private CafeTableOrderRepository orders;
  private MongoTemplate template;
  private CafeTableOccupancy occupancy;
  private CafeTableClaim claim;
  private QuotationService quotations;
  private CustomerDirectory customers;
  private Entitlements entitlements;
  private CafeTableBills service;

  @BeforeEach
  void setUp() {
    tables = mock(CafeTableRepository.class);
    groups = mock(CafeTableGroupRepository.class);
    CafeQrSettingsRepository settingsRepo = mock(CafeQrSettingsRepository.class);
    purchases = mock(PurchaseRepository.class);
    orders = mock(CafeTableOrderRepository.class);
    PurchaseMapper mapper = mock(PurchaseMapper.class);
    template = mock(MongoTemplate.class);
    occupancy = mock(CafeTableOccupancy.class);
    claim = mock(CafeTableClaim.class);
    quotations = mock(QuotationService.class);
    QuotationCreateOrchestrator tokens = mock(QuotationCreateOrchestrator.class);
    customers = mock(CustomerDirectory.class);
    entitlements = mock(Entitlements.class);
    service =
        new CafeTableBills(
            tables, groups, settingsRepo, purchases, mapper, template, occupancy, claim,
            mock(CheckoutService.class), quotations, tokens, customers, entitlements,
            new CafeTablePrepaid(orders));

    table.setId("t1");
    table.setShopId(SHOP);
    table.setName("T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(table));
    when(settingsRepo.findById(SHOP)).thenReturn(Optional.of(settings));
    when(tokens.allocateTokenForNewQuotation(anyString(), anyString())).thenReturn(Optional.of("12"));
    when(quotations.customerOf(eq(SHOP), any())).thenReturn(new BillCustomer("general", null));
    when(quotations.getQuotation(anyString(), eq("u1"), eq(SHOP)))
        .thenAnswer(
            i -> {
              AddToCartResponse r = new AddToCartResponse();
              r.setPurchaseId(i.getArgument(0));
              return r;
            });
    when(mapper.toPurchaseForCart(
            any(), any(), any(), any(), any(), any(), anyString(), anyString(), any(), any()))
        .thenAnswer(
            i -> {
              Purchase p = new Purchase();
              p.setShopId(i.getArgument(6));
              p.setUserId(i.getArgument(7));
              p.setCustomerId(i.getArgument(8));
              p.setStatus(PurchaseStatus.CREATED);
              return p;
            });
    when(groups.save(any(CafeTableGroup.class)))
        .thenAnswer(
            i -> {
              CafeTableGroup g = i.getArgument(0);
              saved.put(g.getId(), g);
              return g;
            });
    when(purchases.save(any(Purchase.class)))
        .thenAnswer(
            i -> {
              Purchase p = i.getArgument(0);
              p.setId("new-bill");
              bills.put(p.getId(), p);
              return p;
            });
    when(purchases.findById(anyString()))
        .thenAnswer(i -> Optional.ofNullable(bills.get(i.<String>getArgument(0))));
    linkWins(true);
    retireMatches(1);
  }

  // ---- which table

  @Test
  void opensASessionAndABillWithTheTableLabel() {
    CreateQuotationRequest request = request();
    request.setCustomerName("Rahul");
    request.setCustomerPhone("9876543210");
    when(quotations.customerOf(SHOP, request)).thenReturn(new BillCustomer("c1", "Rahul"));

    assertEquals("new-bill", service.open(SHOP, "u1", request).getPurchaseId());

    CafeTableGroup group = onlyNewGroup();
    assertEquals("t1", group.getTableId());
    assertEquals(SHOP, group.getShopId());
    assertEquals("Rahul", group.getCustomerName());
    assertEquals("9876543210", group.getCustomerPhone());
    assertEquals(CafeTableGroupStatus.OPEN, group.getStatus());
    assertNotNull(group.getGroupSecret(), "a guest who joins is handed it");
    assertNotNull(group.getBusinessDate());
    assertNotNull(group.getCreatedAt());
    Purchase bill = bills.get("new-bill");
    assertEquals("T1", bill.getTableLabel());
    assertEquals(group.getId(), bill.getCafeTableGroupId());
    assertEquals("c1", bill.getCustomerId());
    assertEquals("Rahul", bill.getCustomerName());
    assertEquals("12", bill.getTokenNo());
    verifyNoInteractions(customers);
  }

  @Test
  void aCounterSessionNeedsNoNameOrPhone() {
    service.open(SHOP, "u1", request());

    CafeTableGroup group = onlyNewGroup();
    assertEquals(null, group.getCustomerName());
    assertEquals(null, group.getCustomerPhone());
    assertEquals("general", bills.get("new-bill").getCustomerId());
  }

  @Test
  void anotherShopsTableIsRefused() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.empty());
    assertThrows(ResourceNotFoundException.class, () -> service.open(SHOP, "u1", request()));
    assertNothingWritten();
  }

  @Test
  void anInactiveTableIsRefused() {
    table.setActive(false);
    assertThrows(ValidationException.class, () -> service.open(SHOP, "u1", request()));
    assertNothingWritten();
  }

  @Test
  void withoutTheFeatureItIsRefused() {
    BaseException notOnPlan = new BaseException(ErrorCode.ACCESS_DENIED, "not on your plan");
    doThrow(notOnPlan).when(entitlements).requireFeature(SHOP, PlanFeature.CAFE_QR_ORDERING);
    assertSame(
        notOnPlan, assertThrows(BaseException.class, () -> service.open(SHOP, "u1", request())));
    assertNothingWritten();
  }

  // ---- the setting

  @Test
  void settingOffReturnsTheHoldingBill() {
    settings.setMultipleCustomersPerTable(false);
    CafeTableGroup held = group("g1", "b1");
    bills.put("b1", bill("b1", "g1", Instant.now().minusSeconds(3600), 1));
    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of(new Session(held, bills.get("b1"), List.of())));

    assertEquals("b1", service.open(SHOP, "u1", request()).getPurchaseId());

    verify(groups, never()).save(any());
    verify(purchases, never()).save(any());
  }

  @Test
  void settingOffReturnsAnOpenBillItsSessionDoesNotName() {
    settings.setMultipleCustomersPerTable(false);
    bills.put("b1", bill("b1", "g1", Instant.now().minusSeconds(3600), 1));
    when(occupancy.holding(SHOP, "t1"))
        .thenReturn(List.of(new Session(group("g1", null), bills.get("b1"), List.of())));

    assertEquals("b1", service.open(SHOP, "u1", request()).getPurchaseId());

    verify(purchases, never()).save(any());
  }

  @Test
  void settingOffMakesTheHoldingSessionsBillWhenItHasNone() {
    settings.setMultipleCustomersPerTable(false);
    CafeTableGroup held = group("g1", null);
    held.setCustomerName("Asha");
    held.setCustomerPhone("9876543210");
    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of(new Session(held, null, List.of())));
    when(customers.findOrCreate(SHOP, "Asha", "9876543210"))
        .thenReturn(new CustomerDirectory.Match("c1", "Asha"));

    assertEquals("new-bill", service.open(SHOP, "u1", request()).getPurchaseId());

    assertEquals("g1", bills.get("new-bill").getCafeTableGroupId());
    assertEquals("c1", bills.get("new-bill").getCustomerId());
    verify(groups, never()).save(any());
  }

  /** One customer per table, paid and food still out (cafe-dine-in-ux G1): no new bill until Served or Free table. */
  @Test
  void settingOffRefusesAPaidTableWhoseFoodIsOut() {
    settings.setMultipleCustomersPerTable(false);
    CafeTableGroup held = group("g1", "b1");
    held.setStatus(CafeTableGroupStatus.CLOSED);
    held.setClosedReason(CafeTableSessionEnd.SETTLED);
    Purchase paid = bill("b1", "g1", Instant.now(), 1);
    paid.setStatus(PurchaseStatus.COMPLETED);
    paid.setSoldAt(Instant.now());
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setQuantity(1);
    CafeKotPunch round = new CafeKotPunch();
    round.setIdempotencyKey("k1");
    round.setDeltas(List.of(d));
    paid.setCafeKotPunches(List.of(round));
    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of(new Session(held, paid, List.of())));

    ValidationException e = assertThrows(ValidationException.class, () -> service.open(SHOP, "u1", request()));

    assertEquals("Table T1 is paid and its food is not marked served. Mark it Served or Free table first.", e.getMessage());
    verify(groups, never()).save(any());
    verify(purchases, never()).save(any());
  }

  @Test
  void settingOnAlwaysStartsANewCustomer() {
    CafeTableGroup held = group("g1", "b1");
    bills.put("b1", bill("b1", "g1", Instant.now().minusSeconds(3600), 1));
    when(occupancy.holding(SHOP, "t1")).thenReturn(List.of(new Session(held, bills.get("b1"), List.of())));

    assertEquals("new-bill", service.open(SHOP, "u1", request()).getPurchaseId());

    onlyNewGroup();
    verifyNoInteractions(claim);
  }

  @Test
  void aClaimedTableGivesThatSessionsBillAfterRenewingTheClaim() {
    settings.setMultipleCustomersPerTable(false);
    CafeTableGroup opening = group("g1", null);
    when(claim.awaitSession("t1")).thenReturn(opening);
    when(claim.renew(eq("t1"), eq("g1"), any())).thenReturn(true);

    assertEquals("new-bill", service.open(SHOP, "u2", requestAs("u2")).getPurchaseId());

    assertEquals("g1", bills.get("new-bill").getCafeTableGroupId());
    InOrder order = inOrder(claim, purchases);
    order.verify(claim).renew(eq("t1"), eq("g1"), any());
    order.verify(purchases).save(any());
    verify(groups, never()).save(any());
  }

  @Test
  void aSessionItsOpenerJustRemovedGetsNoBill() {
    settings.setMultipleCustomersPerTable(false);
    when(claim.awaitSession("t1")).thenReturn(group("g1", null));

    assertTryAgain();
    assertNothingWritten();
  }

  @Test
  void anUnsavedSessionAsksToTryAgain() {
    settings.setMultipleCustomersPerTable(false);
    when(claim.awaitSession("t1")).thenThrow(CafeTableClaim.beingOpened());

    assertTryAgain();
    assertNothingWritten();
  }

  @Test
  void aFailedOpenGivesTheTableBackAndRemovesItsSession() {
    settings.setMultipleCustomersPerTable(false);
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);
    when(claim.releaseUnjoined(eq("t1"), anyString(), any())).thenReturn(true);
    when(purchases.save(any())).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, () -> service.open(SHOP, "u1", request()));

    String id = onlyNewGroup().getId();
    verify(claim).releaseUnjoined(eq("t1"), eq(id), any());
    verify(groups).deleteById(id);
  }

  @Test
  void aFailedOpenLeavesASessionSomeoneElseJoined() {
    settings.setMultipleCustomersPerTable(false);
    when(claim.tryClaim(eq(table), anyString(), any())).thenReturn(true);
    when(purchases.save(any())).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, () -> service.open(SHOP, "u1", request()));

    verify(groups, never()).deleteById(anyString());
  }

  @Test
  void aFailureOnAnotherSessionsBillReleasesNothing() {
    settings.setMultipleCustomersPerTable(false);
    when(occupancy.holding(SHOP, "t1"))
        .thenReturn(List.of(new Session(group("g1", null), null, List.of())));
    when(purchases.save(any())).thenThrow(new IllegalStateException("db"));

    assertThrows(IllegalStateException.class, () -> service.open(SHOP, "u1", request()));

    verify(claim, never()).releaseUnjoined(anyString(), anyString(), any());
    verify(claim, never()).release(anyString(), anyString());
    verify(groups, never()).deleteById(anyString());
  }

  // ---- old empty bills

  @Test
  void anEmptyBillUnderThirtySecondsIsNeverCancelled() {
    emptyBillAtTable(Instant.now().minusSeconds(20));

    service.open(SHOP, "u1", request());

    assertNoneCancelled();
  }

  @Test
  void anOlderEmptyBillIsCancelled() {
    emptyBillAtTable(Instant.now().minusSeconds(31));

    assertEquals("new-bill", service.open(SHOP, "u1", request()).getPurchaseId());

    ArgumentCaptor<Query> which = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> change = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(which.capture(), change.capture(), eq(Purchase.class));
    Document query = which.getValue().getQueryObject();
    assertEquals("old", query.get("_id"));
    assertEquals(SHOP, query.get("shopId"));
    assertEquals(PurchaseStatus.CREATED, query.get("status"));
    assertEquals(new Document("$exists", false), query.get("items.0"));
    assertTrue(query.get("updatedAt", Document.class).containsKey("$lt"));
    assertEquals(
        PurchaseStatus.CANCELLED,
        change.getValue().getUpdateObject().get("$set", Document.class).get("status"));
    ArgumentCaptor<Query> group = ArgumentCaptor.forClass(Query.class);
    verify(template).updateFirst(group.capture(), any(Update.class), eq(CafeTableGroup.class));
    assertEquals("g-old", group.getValue().getQueryObject().get("_id"));
  }

  @Test
  void anEmptyBillThatHoldsAGuestsMoneyIsKept() {
    emptyBillAtTable(Instant.now().minusSeconds(3600));
    CafeTableOrder sent = new CafeTableOrder();
    sent.setGroupId("g-old");
    sent.setStatus(CafeTableOrderStatus.SENT);
    CafeTableOrder.Payment paid = new CafeTableOrder.Payment();
    paid.setMode("CASH");
    paid.setAmount(BigDecimal.TEN);
    sent.getPayments().add(paid);
    when(orders.findByGroupIdIn(any())).thenReturn(List.of(sent));

    service.open(SHOP, "u1", request());

    assertNoneCancelled();
  }

  @Test
  void aSessionWithOrdersLosesItsOldEmptyBillButStaysOpen() {
    emptyBillAtTable(Instant.now().minusSeconds(31));
    when(template.exists(any(Query.class), eq(CafeTableOrder.class))).thenReturn(true);

    service.open(SHOP, "u1", request());

    ArgumentCaptor<Query> group = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> change = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(group.capture(), change.capture(), eq(CafeTableGroup.class));
    assertEquals(
        new Document("_id", "g-old").append("purchaseId", "old"), group.getValue().getQueryObject());
    assertEquals(Set.of("$unset"), change.getValue().getUpdateObject().keySet());
    assertEquals(
        Set.of("purchaseId"),
        change.getValue().getUpdateObject().get("$unset", Document.class).keySet());
  }

  @Test
  void aJustEmptiedOldBillIsNotCancelled() {
    emptyBillAtTable(Instant.now().minusSeconds(5)).setCreatedAt(Instant.now().minusSeconds(7200));

    service.open(SHOP, "u1", request());

    assertNoneCancelled();
  }

  @Test
  void aBillThatGainedAnItemIsNotCancelled() {
    emptyBillAtTable(Instant.now().minusSeconds(3600));
    retireMatches(0);

    service.open(SHOP, "u1", request());

    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
  }

  @Test
  void theEmptyBillOfASessionWithGuestsWaitingIsKept() {
    Purchase empty = emptyBillAtTable(Instant.now().minusSeconds(3600));
    when(occupancy.holding(SHOP, "t1"))
        .thenReturn(List.of(new Session(group("g-old", "old"), empty, List.of())));

    service.open(SHOP, "u1", request());

    assertNoneCancelled();
  }

  @Test
  void anotherTablesAndAnOrdersOwnEmptyBillAreKept() {
    Purchase own = emptyBillAtTable(Instant.now().minusSeconds(3600));
    own.setCafeTableOrderId("o1");
    Purchase elsewhere = bill("b2", "g2", Instant.now().minusSeconds(3600), 0);
    CafeTableGroup other = group("g2", "b2");
    other.setTableId("t2");
    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, PurchaseStatus.CREATED))
        .thenReturn(List.of(own, elsewhere));
    when(groups.findAllById(any())).thenReturn(List.of(group("g-old", null), other));

    service.open(SHOP, "u1", request());

    assertNoneCancelled();
  }

  @Test
  void settingOffGivesBackABillEmptiedAMomentAgo() {
    settings.setMultipleCustomersPerTable(false);
    emptyBillAtTable(Instant.now().minusSeconds(5));
    when(claim.tryClaim(eq(table), eq("g-old"), any())).thenReturn(true);

    assertEquals("old", service.open(SHOP, "u1", request()).getPurchaseId());

    verify(groups, never()).save(any());
  }

  // ---- one bill per session

  @Test
  void counterAndKotTogetherMakeOneBill() {
    CafeTableGroup group = group("g1", null);
    // The Print KOT press sets its bill between this call's read and its write.
    linkWins(false);
    bills.put("kot-bill", bill("kot-bill", "g1", Instant.now(), 0));
    when(groups.findById("g1")).thenReturn(Optional.of(group("g1", "kot-bill")));

    assertEquals("kot-bill", service.ensureTableBill(SHOP, "u1", group, "T1").getId());

    verify(purchases).deleteById("new-bill");
  }

  // ---- helpers

  private static CreateQuotationRequest request() {
    CreateQuotationRequest r = new CreateQuotationRequest();
    r.setBusinessType("cafe");
    r.setCafeTableId("t1");
    return r;
  }

  private CreateQuotationRequest requestAs(String userId) {
    AddToCartResponse r = new AddToCartResponse();
    r.setPurchaseId("new-bill");
    when(quotations.getQuotation("new-bill", userId, SHOP)).thenReturn(r);
    return request();
  }

  private static CafeTableGroup group(String id, String purchaseId) {
    CafeTableGroup g = new CafeTableGroup();
    g.setId(id);
    g.setShopId(SHOP);
    g.setTableId("t1");
    g.setPurchaseId(purchaseId);
    return g;
  }

  private static Purchase bill(String id, String groupId, Instant updatedAt, int items) {
    Purchase p = new Purchase();
    p.setId(id);
    p.setShopId(SHOP);
    p.setStatus(PurchaseStatus.CREATED);
    p.setCafeTableGroupId(groupId);
    p.setUpdatedAt(updatedAt);
    p.setItems(new ArrayList<>());
    for (int i = 0; i < items; i++) {
      p.getItems().add(new PurchaseItem());
    }
    return p;
  }

  private Purchase emptyBillAtTable(Instant updatedAt) {
    Purchase old = bill("old", "g-old", updatedAt, 0);
    bills.put("old", old);
    when(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(SHOP, PurchaseStatus.CREATED))
        .thenReturn(List.of(old));
    when(groups.findAllById(any())).thenReturn(List.of(group("g-old", "old")));
    return old;
  }

  private void linkWins(boolean wins) {
    when(template.findAndModify(
            any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTableGroup.class)))
        .thenReturn(wins ? new CafeTableGroup() : null);
  }

  private void retireMatches(long matched) {
    when(template.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenReturn(UpdateResult.acknowledged(matched, matched, null));
  }

  private CafeTableGroup onlyNewGroup() {
    assertEquals(1, saved.size(), "one new session");
    return saved.values().iterator().next();
  }

  private void assertTryAgain() {
    BaseException e = assertThrows(BaseException.class, () -> service.open(SHOP, "u1", request()));
    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, e.getErrorCode());
    assertEquals("This table is being opened. Try again.", e.getMessage());
  }

  private void assertNothingWritten() {
    verify(groups, never()).save(any());
    verify(purchases, never()).save(any());
    assertNoneCancelled();
  }

  private void assertNoneCancelled() {
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class));
  }
}
