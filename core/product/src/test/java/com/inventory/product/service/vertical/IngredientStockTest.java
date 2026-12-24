package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Inventory;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.util.List;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class IngredientStockTest {

  private final MongoTemplate mongo = mock(MongoTemplate.class);
  private final ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
  private final ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);

  private static Inventory lot(Integer current, BigDecimal display) {
    Inventory lot = new Inventory();
    lot.setId("lot-1");
    lot.setCurrentBaseCount(current);
    lot.setCurrentCount(display);
    return lot;
  }

  private void matched(long n) {
    when(mongo.updateFirst(query.capture(), update.capture(), eq(Inventory.class)))
        .thenReturn(UpdateResult.acknowledged(n, n, null));
  }

  @Test
  void aTakeIsGuardedAndMovesTheDisplayCount() {
    matched(1);
    IngredientStock.change(mongo, "shop-1", lot(1000, new BigDecimal("1")), -250, 1000, "test");
    Document q = query.getValue().getQueryObject();
    assertEquals("lot-1", q.get("_id"));
    assertEquals("shop-1", q.get("shopId"));
    assertEquals(250, ((Document) q.get("currentBaseCount")).get("$gte"));
    Document inc = (Document) update.getValue().getUpdateObject().get("$inc");
    assertEquals(-250, inc.get("currentBaseCount"));
    assertEquals(new Decimal128(new BigDecimal("-0.2500")), inc.get("currentCount"));
  }

  @Test
  void anAddLeavesAMissingDisplayCountAlone() {
    matched(1);
    IngredientStock.change(mongo, "shop-1", lot(0, null), 200, 1, "test");
    Document inc = (Document) update.getValue().getUpdateObject().get("$inc");
    assertEquals(200, inc.get("currentBaseCount"));
    assertNull(inc.get("currentCount"));
  }

  @Test
  void aGuardMissThrows() {
    matched(0);
    assertThrows(IllegalStateException.class,
        () -> IngredientStock.change(mongo, "shop-1", lot(10, null), -50, 1, "test"));
  }

  @Test
  void wholeNumbersOnly() {
    assertEquals(5, IngredientStock.whole(new BigDecimal("5.00"), 1, "msg"));
    assertEquals(0, IngredientStock.whole(BigDecimal.ZERO, 0, "msg"));
    assertThrows(ValidationException.class, () -> IngredientStock.whole(new BigDecimal("1.5"), 0, "msg"));
    assertThrows(ValidationException.class, () -> IngredientStock.whole(BigDecimal.ZERO, 1, "msg"));
    assertThrows(ValidationException.class, () -> IngredientStock.whole(new BigDecimal("-1"), 0, "msg"));
    assertThrows(ValidationException.class, () -> IngredientStock.whole(null, 0, "msg"));
    assertThrows(ValidationException.class, () -> IngredientStock.whole(new BigDecimal("1e12"), 0, "msg"));
  }

  @Test
  void amountsAboveTheCapAreRefused() {
    assertEquals(IngredientStock.MAX_QUANTITY,
        IngredientStock.whole(BigDecimal.valueOf(IngredientStock.MAX_QUANTITY), 0, "msg"));
    ValidationException e = assertThrows(ValidationException.class,
        () -> IngredientStock.whole(BigDecimal.valueOf(IngredientStock.MAX_QUANTITY + 1L), 0, "msg"));
    assertEquals("Enter at most 100,000,000 (in the ingredient's unit)", e.getMessage());
  }

  @Test
  void anAddPastTheLargestLotIsRefused() {
    matched(1);
    assertThrows(ValidationException.class,
        () -> IngredientStock.change(mongo, "shop-1", lot(Integer.MAX_VALUE - 5, null), 10, 1, "test"));
    verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(Inventory.class));
  }

  @Test
  void anAddIsGuardedAgainstOverflowInTheDatabase() {
    matched(1);
    IngredientStock.change(mongo, "shop-1", lot(0, null), 200, 1, "test");
    assertEquals(Integer.MAX_VALUE - 200,
        ((Document) query.getValue().getQueryObject().get("currentBaseCount")).get("$lte"));
  }

  @Test
  void stockAddsUpInLong() {
    assertEquals(2L * Integer.MAX_VALUE,
        IngredientStock.stock(List.of(lot(Integer.MAX_VALUE, null), lot(Integer.MAX_VALUE, null))));
  }

  @Test
  void requestIdShape() {
    assertEquals("abcd-1234_XY", IngredientStock.requestId(" abcd-1234_XY "));
    assertThrows(ValidationException.class, () -> IngredientStock.requestId(null));
    assertThrows(ValidationException.class, () -> IngredientStock.requestId("short"));
    assertThrows(ValidationException.class, () -> IngredientStock.requestId("has|pipe-123"));
  }

  @Test
  void stockSumsOnlyPositiveBaseCounts() {
    Inventory empty = lot(0, null);
    Inventory legacy = lot(null, null);
    assertEquals(1000, IngredientStock.stock(List.of(lot(1000, null), empty, legacy)));
  }
}
