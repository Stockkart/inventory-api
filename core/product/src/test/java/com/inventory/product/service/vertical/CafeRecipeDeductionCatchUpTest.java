package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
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
