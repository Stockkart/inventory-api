package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.WriteError;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.UpdateOptions;
import java.time.Instant;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class CafeStockHoldServiceTest {

  private MongoCollection<Document> collection;
  private CafeStockHoldService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    MongoTemplate template = mock(MongoTemplate.class);
    collection = mock(MongoCollection.class);
    when(template.getCollection(CafeStockHoldService.COLLECTION)).thenReturn(collection);
    service = new CafeStockHoldService(template);
  }

  private static MongoWriteException writeError(int code) {
    return new MongoWriteException(new WriteError(code, "boom", new BsonDocument()), new ServerAddress());
  }

  @Test
  void aRealDatabaseErrorIsNotSwallowedAsSoldOut() {
    when(collection.updateOne(any(Bson.class), any(Bson.class), any(UpdateOptions.class)))
        .thenThrow(writeError(13));
    assertThrows(
        MongoWriteException.class,
        () -> service.claim("s", "lot", "o1", 1, 5, Instant.now().plusSeconds(60)));
  }

  @Test
  void aPastExpiryIsRefusedBeforeAnyWrite() {
    assertThrows(
        ValidationException.class,
        () -> service.claim("s", "lot", "o1", 1, 5, Instant.now().minusSeconds(1)));
  }
}
