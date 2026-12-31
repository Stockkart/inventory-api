package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.rest.dto.response.CafeCounterWaitingResponse;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** The counter's paid tokens waiting for food, and their Served press (cafe-dine-in-ux I8). */
class CafeCounterServingTest {

  private static final String SHOP = "shop-1";

  private MongoTemplate template;
  private CafeCounterServing serving;

  @BeforeEach
  void setUp() {
    template = mock(MongoTemplate.class);
    serving = new CafeCounterServing(template);
    when(template.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
  }

  @Test
  void listsOnlyPaidCounterBillsWithFoodStillInTheKitchenOldestFirst() {
    Purchase later = bill("p2", Instant.parse("2026-12-31T06:00:00Z"), CafeTableServingTest.punch("k1", 1));
    Purchase earlier = bill("p1", Instant.parse("2026-12-31T05:00:00Z"), CafeTableServingTest.punch("k2", 2));
    earlier.getCafeKotPunches().get(0).setOrderType(CafeOrderType.TAKE_AWAY);
    Purchase cancelOnly = bill("p3", Instant.parse("2026-12-31T05:30:00Z"), CafeTableServingTest.punch("k3", -1));
    when(template.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(later, earlier, cancelOnly));

    List<CafeCounterWaitingResponse> waiting = serving.waiting(SHOP, Instant.parse("2026-12-31T07:00:00Z"));

    assertEquals(List.of("p1", "p2"), waiting.stream().map(CafeCounterWaitingResponse::purchaseId).toList());
    CafeCounterWaitingResponse first = waiting.get(0);
    assertEquals("14", first.tokenNo());
    assertEquals(3, first.itemCount());
    assertEquals(new BigDecimal("45"), first.grandTotal());
    assertTrue(first.takeAway());
  }

  @Test
  void theQueryAsksForTodaysPaidCounterBillsWithAnUnservedRound() {
    when(template.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of());
    serving.waiting(SHOP, Instant.parse("2026-12-31T07:00:00Z"));
    org.mockito.ArgumentCaptor<Query> query = org.mockito.ArgumentCaptor.forClass(Query.class);
    verify(template).find(query.capture(), eq(Purchase.class));
    String q = query.getValue().getQueryObject().toString();
    assertTrue(q.contains("cafeTableGroupId=null"), q);
    assertTrue(q.contains("COMPLETED"), q);
    assertTrue(q.contains("soldAt"), q);
    assertTrue(q.contains("cafeKotPunches"), q);
  }

  @Test
  void servedMarksEveryRoundWithFoodAndNothingElse() {
    CafeKotPunch served = CafeTableServingTest.punch("k2", 1);
    served.setServedAt(Instant.now());
    Purchase bill =
        bill("p1", Instant.now(), CafeTableServingTest.punch("k1", 2), served, CafeTableServingTest.punch("k3", -1));
    when(template.findOne(any(Query.class), eq(Purchase.class))).thenReturn(bill);

    CafeServedResponse out = serving.served(SHOP, "u1", "p1");

    assertEquals(1, out.rounds());
    assertNotNull(out.servedAt());
    verify(template, times(1)).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void servedWithNothingInTheKitchenWritesNothing() {
    when(template.findOne(any(Query.class), eq(Purchase.class)))
        .thenReturn(bill("p1", Instant.now(), CafeTableServingTest.punch("k3", -1)));
    CafeServedResponse out = serving.served(SHOP, "u1", "p1");
    assertEquals(0, out.rounds());
    assertNull(out.servedAt());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void notServedTakesBackOnlyTheLastPress() {
    Instant first = Instant.parse("2026-12-31T05:00:00Z");
    Instant last = Instant.parse("2026-12-31T06:00:00Z");
    CafeKotPunch a = CafeTableServingTest.punch("k1", 1);
    a.setServedAt(first);
    CafeKotPunch b = CafeTableServingTest.punch("k2", 1);
    b.setServedAt(last);
    when(template.findOne(any(Query.class), eq(Purchase.class))).thenReturn(bill("p1", Instant.now(), a, b));

    assertEquals(1, serving.notServed(SHOP, "p1").rounds());
    verify(template, times(1)).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
  }

  @Test
  void refusesATablesBillAnotherShopsBillAndAnUndoWithNothingServed() {
    Purchase table = bill("p1", Instant.now(), CafeTableServingTest.punch("k1", 1));
    table.setCafeTableGroupId("g1");
    when(template.findOne(any(Query.class), eq(Purchase.class))).thenReturn(table);
    assertThrows(ValidationException.class, () -> serving.served(SHOP, "u1", "p1"));

    when(template.findOne(any(Query.class), eq(Purchase.class))).thenReturn(null);
    assertThrows(ResourceNotFoundException.class, () -> serving.served(SHOP, "u1", "nope"));

    when(template.findOne(any(Query.class), eq(Purchase.class)))
        .thenReturn(bill("p1", Instant.now(), CafeTableServingTest.punch("k1", 1)));
    assertThrows(ValidationException.class, () -> serving.notServed(SHOP, "p1"));
  }

  private static Purchase bill(String id, Instant soldAt, CafeKotPunch... punches) {
    Purchase bill = new Purchase();
    bill.setId(id);
    bill.setShopId(SHOP);
    bill.setTokenNo("14");
    bill.setSoldAt(soldAt);
    bill.setGrandTotal(new BigDecimal("45"));
    bill.setPaymentMethod("CASH");
    PurchaseItem naan = new PurchaseItem();
    naan.setQuantity(new BigDecimal("2"));
    PurchaseItem tea = new PurchaseItem();
    tea.setQuantity(BigDecimal.ONE);
    bill.setItems(new ArrayList<>(List.of(naan, tea)));
    bill.setCafeKotPunches(new ArrayList<>(List.of(punches)));
    return bill;
  }
}
