package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.loyalty.domain.model.CounterCode;
import java.time.Instant;
import java.time.LocalDate;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class CounterCodeStoreTest {

  private static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");

  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private CounterCodeStore store;

  @Test
  void aTryIsSpentOnlyUnderFiveAndBeforeExpiry() {
    store.takeTry("JOIN|shop-1|a@x.in", NOW);

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findAndModify(query.capture(), any(Update.class), any(FindAndModifyOptions.class),
        eq(CounterCode.class));
    assertEquals(new Document("_id", "JOIN|shop-1|a@x.in")
        .append("attempts", new Document("$lt", 5))
        .append("expiresAt", new Document("$gt", NOW)), query.getValue().getQueryObject());
  }

  @Test
  void aCodeIsClaimedByIdAndHash() {
    store.claim("id-1", "hash");

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findAndRemove(query.capture(), eq(CounterCode.class));
    assertEquals(new Document("_id", "id-1").append("otpHash", "hash"), query.getValue().getQueryObject());
  }

  @Test
  void aSendIsTakenOnlyUnderTheLimit() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(Document.class), eq("loyalty_code_sends"))).thenReturn(new Document("count", 1));

    assertTrue(store.takeSend("email|a@x.in", 5, LocalDate.of(2026, 12, 26)));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findAndModify(query.capture(), any(Update.class), any(FindAndModifyOptions.class),
        eq(Document.class), eq("loyalty_code_sends"));
    assertEquals(new Document("_id", "email|a@x.in|2026-12-26").append("count", new Document("$lt", 5)),
        query.getValue().getQueryObject());
  }

  @Test
  void aUsedUpLimitShowsAsADuplicateKeyAndRefuses() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(Document.class), eq("loyalty_code_sends"))).thenThrow(new DuplicateKeyException("full"));

    assertFalse(store.takeSend("email|a@x.in", 5, LocalDate.of(2026, 12, 26)));
  }
}
