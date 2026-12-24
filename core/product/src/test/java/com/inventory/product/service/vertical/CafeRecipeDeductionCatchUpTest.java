package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.mongodb.client.result.UpdateResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class CafeRecipeDeductionCatchUpTest {

  static final String SHOP = "shop-1";

  private MongoTemplate mongo;
  private CafeRecipeDeduction deduction;

  @BeforeEach
  void setUp() {
    mongo = mock(MongoTemplate.class);
    deduction = spy(new CafeRecipeDeduction(mongo, mock(MongoTx.class)));
  }

  void cutoff(Instant at) {
    CafeRecipeCutoff c = new CafeRecipeCutoff();
    c.setId(SHOP);
    c.setShopId(SHOP);
    c.setFirstRecipeAt(at);
    when(mongo.findById(SHOP, CafeRecipeCutoff.class)).thenReturn(c);
  }

  static Purchase bill(String id) {
    Purchase p = new Purchase();
    p.setId(id);
    return p;
  }

  Query billQuery() {
    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    verify(mongo).find(q.capture(), eq(Purchase.class));
    return q.getValue();
  }

  static Instant soldFrom(Query q) {
    Object gte = ((Document) q.getQueryObject().get("soldAt")).get("$gte");
    return gte instanceof Date d ? d.toInstant() : (Instant) gte;
  }

  @Test
  void aShopWithoutRecipesDoesNothing() {
    deduction.catchUp(SHOP);

    verify(mongo, never()).find(any(Query.class), eq(Purchase.class));
    verify(deduction, never()).deductBill(anyString(), anyString());
  }

  @Test
  void aRecentCutoffWinsOverTwoDays() {
    Instant firstRecipe = Instant.now().minus(Duration.ofHours(3));
    cutoff(firstRecipe);

    deduction.catchUp(SHOP);

    Query q = billQuery();
    assertEquals(firstRecipe, soldFrom(q));
    Document filter = q.getQueryObject();
    assertEquals(SHOP, filter.get("shopId"));
    assertEquals(PurchaseStatus.COMPLETED, filter.get("status"));
    assertEquals(new Document("$ne", true), filter.get("stockDeducted"));
    assertEquals("menu", filter.get("items.sellMode"));
    assertEquals(new Document("soldAt", 1), q.getSortObject());
    assertEquals(CafeRecipeDeduction.BATCH, q.getLimit());
  }

  @Test
  void anOldCutoffLooksBackTwoDaysOnly() {
    cutoff(Instant.now().minus(Duration.ofDays(30)));

    deduction.catchUp(SHOP);

    Instant from = soldFrom(billQuery());
    Instant twoDaysAgo = Instant.now().minus(Duration.ofDays(2));
    assertTrue(Math.abs(Duration.between(from, twoDaysAgo).toSeconds()) < 60, from.toString());
  }

  @Test
  void billsAreDeductedOldestFirstAndOneFailureDoesNotStopTheOthers() {
    cutoff(Instant.now().minus(Duration.ofHours(3)));
    when(mongo.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(bill("old"), bill("new")));
    doThrow(new IllegalStateException("lot changed")).when(deduction).deductBill(SHOP, "old");
    doReturn(true).when(deduction).deductBill(SHOP, "new");

    deduction.catchUp(SHOP);

    verify(deduction).deductBill(SHOP, "old");
    verify(deduction).deductBill(SHOP, "new");
  }

  @Test
  void aBusyTurnIsNotCountedAsAnAttempt() {
    cutoff(Instant.now().minus(Duration.ofHours(3)));
    when(mongo.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(bill("b1"), bill("b2")));
    doThrow(new BaseException(ErrorCode.SERVICE_BUSY, "busy")).when(deduction).deductBill(SHOP, "b1");

    deduction.catchUp(SHOP);

    verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Purchase.class));
    verify(deduction, never()).deductBill(SHOP, "b2"); // the turn is taken: leave the rest to the next bill
  }

  @Test
  void finishPendingRunsOnTheCallersThread() {
    cutoff(Instant.now().minus(Duration.ofHours(3)));
    when(mongo.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(bill("b1")));
    doReturn(true).when(deduction).deductBill(SHOP, "b1");

    deduction.finishPending(SHOP);

    verify(deduction).deductBill(SHOP, "b1");
  }

  @Test
  void aFailedBillIsCountedAndLeftOutAfterThreeAttempts() {
    cutoff(Instant.now().minus(Duration.ofHours(3)));
    when(mongo.find(any(Query.class), eq(Purchase.class))).thenReturn(List.of(bill("bad")));
    doThrow(new IllegalStateException("lot changed")).when(deduction).deductBill(SHOP, "bad");

    deduction.catchUp(SHOP);

    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> u =
        ArgumentCaptor.forClass(Update.class);
    verify(mongo).updateFirst(q.capture(), u.capture(), eq(Purchase.class));
    assertEquals("bad", q.getValue().getQueryObject().get("_id"));
    assertEquals(SHOP, q.getValue().getQueryObject().get("shopId"));
    assertEquals(new Document("recipeAttempts", 1), u.getValue().getUpdateObject().get("$inc"));
    assertEquals(new Document("$not", new Document("$gte", CafeRecipeDeduction.MAX_ATTEMPTS)),
        billQuery().getQueryObject().get("recipeAttempts"));
  }

  @Test
  void fiftyOneFailingBillsDoNotStarveAGoodOne() {
    cutoff(Instant.now().minus(Duration.ofHours(3)));
    // a tiny "purchases" collection: oldest first, attempts counted, the query's attempt filter applied
    Map<String, Integer> attempts = new LinkedHashMap<>();
    for (int i = 0; i < 51; i++) {
      attempts.put(String.format("bad-%02d", i), 0);
      doThrow(new IllegalStateException("bad bill")).when(deduction).deductBill(SHOP, String.format("bad-%02d", i));
    }
    attempts.put("good", 0);
    List<String> deducted = new ArrayList<>();
    doAnswer(inv -> deducted.add("good")).when(deduction).deductBill(SHOP, "good");
    when(mongo.find(any(Query.class), eq(Purchase.class))).thenAnswer(inv -> {
      Query q = inv.getArgument(0);
      Object limit = ((Document) q.getQueryObject().getOrDefault("recipeAttempts", new Document())).get("$not");
      int max = limit == null ? Integer.MAX_VALUE : ((Document) limit).getInteger("$gte");
      return attempts.entrySet().stream()
          .filter(e -> !deducted.contains(e.getKey()) && e.getValue() < max)
          .limit(q.getLimit())
          .map(e -> bill(e.getKey()))
          .toList();
    });
    when(mongo.updateFirst(any(Query.class), any(Update.class), eq(Purchase.class)))
        .thenAnswer(inv -> {
          attempts.merge((String) ((Query) inv.getArgument(0)).getQueryObject().get("_id"), 1, Integer::sum);
          return UpdateResult.acknowledged(1, 1L, null);
        });

    for (int sale = 0; sale < 6 && deducted.isEmpty(); sale++) {
      deduction.catchUp(SHOP);
    }

    assertEquals(List.of("good"), deducted);
  }

  @Test
  void insideATransactionItDoesNothing() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    try {
      deduction.catchUp(SHOP);
    } finally {
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
    verifyNoInteractions(mongo);
  }

  @Test
  void aFailingReadIsLoggedNotThrown() {
    when(mongo.findById(SHOP, CafeRecipeCutoff.class)).thenThrow(new IllegalStateException("db down"));

    deduction.catchUp(SHOP);
  }
}
