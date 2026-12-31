package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/**
 * The Served press and its undo without a database (cafe-dine-in-ux F3, F4): what is a round with
 * the kitchen, and the cases that must write nothing. The writes themselves are in {@link
 * CafeTableServingMongoTest}.
 */
class CafeTableServingTest {

  private static final String SHOP = "shop-1";

  private CafeTableGroupRepository groups;
  private CafeTableOrderRepository orders;
  private MongoTemplate template;
  private CafeTableServing serving;
  private CafeTableGroup group;

  @BeforeEach
  void setUp() {
    groups = mock(CafeTableGroupRepository.class);
    orders = mock(CafeTableOrderRepository.class);
    template = mock(MongoTemplate.class);
    serving = new CafeTableServing(groups, orders, template);
    group = new CafeTableGroup();
    group.setId("g1");
    group.setShopId(SHOP);
    when(groups.findByIdAndShopId("g1", SHOP)).thenReturn(Optional.of(group));
  }

  @Test
  void aRoundIsWithTheKitchenUntilServedUnlessItOnlyCancelsOrIsAPhoneOrders() {
    assertTrue(CafeTableServing.isInKitchen(punch("k1", 2)));
    assertFalse(CafeTableServing.isInKitchen(punch("k2", -1)), "a cancellation sends no food");
    assertFalse(CafeTableServing.isInKitchen(punch("qr-abc", 1)), "a phone order is served by delivering it");
    CafeKotPunch served = punch("k3", 1);
    served.setServedAt(Instant.now());
    assertFalse(CafeTableServing.isInKitchen(served));
    CafeKotPunch noKey = punch(null, 1);
    assertTrue(CafeTableServing.isInKitchen(noKey));

    Purchase bill = new Purchase();
    assertEquals(0, CafeTableServing.roundsInKitchen(bill), "no punches at all");
    bill.setCafeKotPunches(new ArrayList<>(List.of(punch("k1", 2), punch("k2", -1), served, punch("k4", 3))));
    assertEquals(2, CafeTableServing.roundsInKitchen(bill));
    assertEquals(0, CafeTableServing.roundsInKitchen(null));
  }

  /** The earlier version (#454) served a round by delivering its counter record (cafe-dine-in-ux I3). */
  @Test
  void aRoundWhoseCounterRecordWasDeliveredOrTakenBackIsServed() {
    Purchase bill = new Purchase();
    bill.setCafeKotPunches(new ArrayList<>(List.of(punch("k1", 2), punch("k2", 1), punch("k3", 1), punch("k4", 1))));
    CafeTableOrder delivered = record("punch-k1");
    delivered.setDeliveredAt(Instant.now());
    CafeTableOrder takenBack = record("punch-k2");
    takenBack.setStatus(CafeTableOrderStatus.REJECTED);
    CafeTableOrder cooking = record("punch-k3");
    CafeTableOrder phone = record("punch-k4");
    phone.setCounter(false);
    phone.setDeliveredAt(Instant.now());

    List<CafeTableOrder> party = List.of(delivered, takenBack, cooking, phone);
    assertEquals(Set.of("punch-k1", "punch-k2"), CafeTableServing.servedEarlier(party));
    assertEquals(2, CafeTableServing.roundsInKitchen(bill, party), "k3 cooking there, k4 has no record");
  }

  private static CafeTableOrder record(String punchId) {
    CafeTableOrder o = new CafeTableOrder();
    o.setCounter(true);
    o.setStatus(CafeTableOrderStatus.SENT);
    o.setPunchId(punchId);
    return o;
  }

  @Test
  void nothingInTheKitchenMarksNothingAndKeepsTheLastPress() {
    Instant last = Instant.parse("2026-12-31T10:00:00Z");
    group.setServedAt(last);
    when(template.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of());
    when(orders.findByGroupId("g1")).thenReturn(List.of());

    CafeServedResponse out = serving.served(SHOP, "u1", "g1", "key-1");

    assertEquals(new CafeServedResponse("g1", last, 0, 0), out);
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void aRetryOfThePressWritesNothing() {
    group.setServedKey("key-1");

    serving.served(SHOP, "u1", "g1", "key-1");

    verify(template, never()).find(any(Query.class), any(Class.class));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void undoWithNothingMarkedSaysSoAndARetryOfAnUndoWritesNothing() {
    assertThrows(ValidationException.class, () -> serving.notServed(SHOP, "g1", "key-2"));

    group.setUnservedKey("key-2");
    serving.notServed(SHOP, "g1", "key-2");
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
    verify(template, never()).updateMulti(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void needsAShopAKeyAndThePartyOfThisShop() {
    assertThrows(AuthenticationException.class, () -> serving.served(null, "u1", "g1", "k"));
    assertThrows(ValidationException.class, () -> serving.served(SHOP, "u1", "g1", " "));
    assertThrows(ValidationException.class, () -> serving.notServed(SHOP, "g1", null));
    when(groups.findByIdAndShopId("g2", SHOP)).thenReturn(Optional.empty());
    assertThrows(ResourceNotFoundException.class, () -> serving.served(SHOP, "u1", "g2", "k"));
  }

  static CafeKotPunch punch(String key, int quantity) {
    CafeKotPunchDelta d = new CafeKotPunchDelta();
    d.setQuantity(quantity);
    CafeKotPunch p = new CafeKotPunch();
    p.setPunchId("punch-" + key);
    p.setIdempotencyKey(key);
    p.setDeltas(new ArrayList<>(List.of(d)));
    return p;
  }
}
