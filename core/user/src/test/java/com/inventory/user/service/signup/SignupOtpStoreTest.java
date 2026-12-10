package com.inventory.user.service.signup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.user.domain.model.SignupOtp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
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
class SignupOtpStoreTest {

  private static final Instant NOW = Instant.parse("2026-12-10T06:00:00Z");

  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private SignupOtpStore store;

  @Test
  void takeTryOnlyWhileUnderFiveAndNotExpired() {
    SignupOtp record = SignupOtp.builder().id("r1").email("a@x.com").attempts(1).build();
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(SignupOtp.class))).thenReturn(record);

    assertEquals(Optional.of(record), store.takeTry("a@x.com", NOW));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    ArgumentCaptor<FindAndModifyOptions> options = ArgumentCaptor.forClass(FindAndModifyOptions.class);
    verify(mongoTemplate).findAndModify(query.capture(), update.capture(), options.capture(), eq(SignupOtp.class));
    assertEquals(new Document("email", "a@x.com")
            .append("attempts", new Document("$lt", 5))
            .append("expiresAt", new Document("$gt", NOW)),
        query.getValue().getQueryObject());
    assertEquals(new Document("$inc", new Document("attempts", 1)), update.getValue().getUpdateObject());
    assertTrue(options.getValue().isReturnNew());
    assertFalse(options.getValue().isUpsert());
  }

  @Test
  void claimMatchesIdAndHash() {
    store.claim("r1", "hash");

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findAndRemove(query.capture(), eq(SignupOtp.class));
    assertEquals(new Document("_id", "r1").append("otpHash", "hash"), query.getValue().getQueryObject());
  }

  @Test
  void takeSendUpsertsUnderFive() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(Document.class), eq(SignupOtpStore.SENDS_COLLECTION))).thenReturn(new Document("count", 1));

    assertTrue(store.takeSend("a@x.com", LocalDate.of(2026, 12, 10)));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    ArgumentCaptor<FindAndModifyOptions> options = ArgumentCaptor.forClass(FindAndModifyOptions.class);
    verify(mongoTemplate).findAndModify(query.capture(), update.capture(), options.capture(),
        eq(Document.class), eq("signup_otp_sends"));
    assertEquals(new Document("_id", "a@x.com|2026-12-10").append("count", new Document("$lt", 5)),
        query.getValue().getQueryObject());
    // end of 10 Dec in India plus one day: 12 Dec 00:00 IST
    assertEquals(new Document("$inc", new Document("count", 1))
            .append("$setOnInsert", new Document("expiresAt", Instant.parse("2026-12-11T18:30:00Z"))),
        update.getValue().getUpdateObject());
    assertTrue(options.getValue().isUpsert());
  }

  @Test
  void takeSendAtFiveIsRefused() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(Document.class), eq(SignupOtpStore.SENDS_COLLECTION))).thenThrow(new DuplicateKeyException("dup"));

    assertFalse(store.takeSend("a@x.com", LocalDate.of(2026, 12, 10)));
  }

  @Test
  void upsertReplacesCodeAndResetsAttempts() {
    SignupOtp record = SignupOtp.builder().email("a@x.com").otpHash("h").passwordHash("p").name("A")
        .lastSentAt(NOW).expiresAt(NOW.plusSeconds(600)).attempts(3).build();

    store.upsert(record);

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).upsert(query.capture(), update.capture(), eq(SignupOtp.class));
    assertEquals(new Document("email", "a@x.com"), query.getValue().getQueryObject());
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    assertEquals("h", set.get("otpHash"));
    assertEquals("p", set.get("passwordHash"));
    assertEquals(NOW, set.get("lastSentAt"));
    assertEquals(NOW.plusSeconds(600), set.get("expiresAt"));
    assertEquals(0, set.get("attempts"));
  }

  @Test
  void collectionNames() {
    assertEquals("signup_otps", SignupOtp.COLLECTION);
    assertEquals("signup_otp_sends", SignupOtpStore.SENDS_COLLECTION);
  }
}
