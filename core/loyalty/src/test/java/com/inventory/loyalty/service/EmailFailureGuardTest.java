package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.loyalty.domain.model.LoyaltyMembership;
import com.mongodb.client.result.UpdateResult;
import java.time.Instant;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class EmailFailureGuardTest {

  private static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");

  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private EmailFailureGuard guard;

  private static LoyaltyMembership counted(int failures) {
    LoyaltyMembership m = new LoyaltyMembership();
    m.setEmailFailures(failures);
    return m;
  }

  private void current(LoyaltyMembership result) {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(LoyaltyMembership.class))).thenReturn(result);
  }

  private void fresh(int matched) {
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(LoyaltyMembership.class)))
        .thenReturn(UpdateResult.acknowledged(matched, (long) matched, null));
  }

  @Test
  void aTryIsTakenOnlyWhileUnderFiveInTheWindow() {
    current(counted(2));

    assertTrue(guard.takeTry("m-1", NOW));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findAndModify(query.capture(), any(Update.class), any(FindAndModifyOptions.class),
        eq(LoyaltyMembership.class));
    assertEquals(new Document("_id", "m-1")
        .append("emailFailuresSince", new Document("$gt", NOW.minusSeconds(900)))
        .append("emailFailures", new Document("$lt", 5)), query.getValue().getQueryObject());
  }

  @Test
  void theFifthTryStartsTheFifteenMinutesAgain() {
    current(counted(5));
    fresh(1);

    assertTrue(guard.takeTry("m-1", NOW));

    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateFirst(any(Query.class), update.capture(), eq(LoyaltyMembership.class));
    assertEquals(new Document("$set", new Document("emailFailuresSince", NOW)), update.getValue().getUpdateObject());
  }

  @Test
  void anOldWindowStartsAgain() {
    current(null);
    fresh(1);

    assertTrue(guard.takeTry("m-1", NOW));
  }

  @Test
  void noTryIsLeftWhenTheWindowIsFull() {
    current(null);
    fresh(0);

    assertFalse(guard.takeTry("m-1", NOW));
  }
}
