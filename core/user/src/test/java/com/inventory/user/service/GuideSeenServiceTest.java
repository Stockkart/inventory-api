package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.UserAccount;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** guided-tour R4.2 to R4.4: one id at a time, checked, capped, and only the list is written. */
@ExtendWith(MockitoExtension.class)
class GuideSeenServiceTest {

  @Mock private MongoTemplate mongoTemplate;
  @Mock private AuthCache authCache;
  @InjectMocks private GuideSeenService service;

  private static UserAccount accountSeeing(String... ids) {
    UserAccount a = new UserAccount();
    a.setUserId("u1");
    a.setSeenGuides(new ArrayList<>(List.of(ids)));
    return a;
  }

  @Test
  void addsTheIdWithOneUpdateOfTheListOnlyAndForgetsTheCachedUser() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(UserAccount.class))).thenReturn(accountSeeing("scan-sell"));

    List<String> seen = service.markSeen("u1", "scan-sell");

    assertThat(seen).containsExactly("scan-sell");
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).findAndModify(query.capture(), update.capture(), any(FindAndModifyOptions.class),
        eq(UserAccount.class));
    // the caller's own record, and only while the id is listed or there is room for one more
    Document filter = query.getValue().getQueryObject();
    assertThat(filter.get("_id")).isEqualTo("u1");
    assertThat(filter.toJson()).contains("\"seenGuides\": \"scan-sell\"").contains("\"seenGuides.49\": {\"$exists\": false}");
    // nothing but the list is written: no $set, so sessions and the rest of the account stay as they are
    Document change = update.getValue().getUpdateObject();
    assertThat(change.keySet()).containsExactly("$addToSet");
    assertThat(change.get("$addToSet", Document.class)).containsOnlyKeys("seenGuides");
    verify(mongoTemplate, never()).save(any());
    verify(authCache).evictUser("u1");
  }

  @ParameterizedTest
  @ValueSource(strings = {"scan-sell", "product-entry", "get-started.6b1baa7d0dfe081cd796cb4b", "a", "0x"})
  void acceptsGuideIds(String id) {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(UserAccount.class))).thenReturn(accountSeeing(id));

    assertThat(service.markSeen("u1", id)).containsExactly(id);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {
      "", " ", "Scan-Sell", "scan sell", "scan_sell", ".hidden", "-x", "a/b", "../users", "a:b", "$where",
      "{\"$ne\":1}", "scan-sell\n", "a%2fb",
      // 65 characters
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
  void refusesAnythingThatIsNotAGuideIdWithoutTouchingTheDatabase(String id) {
    assertThatThrownBy(() -> service.markSeen("u1", id)).isInstanceOf(ValidationException.class);

    verifyNoInteractions(mongoTemplate, authCache);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void refusesACallWithoutAUser(String userId) {
    assertThatThrownBy(() -> service.markSeen(userId, "scan-sell")).isInstanceOf(AuthenticationException.class);

    verifyNoInteractions(mongoTemplate, authCache);
  }

  @Test
  void aFullListRefusesANewId() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(UserAccount.class))).thenReturn(null);
    when(mongoTemplate.exists(any(Query.class), eq(UserAccount.class))).thenReturn(true);

    assertThatThrownBy(() -> service.markSeen("u1", "one-too-many"))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("Too many");
    verify(authCache, never()).evictUser(any());
  }

  @Test
  void anAccountThatNoLongerExistsIsNotAuthenticated() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(UserAccount.class))).thenReturn(null);
    when(mongoTemplate.exists(any(Query.class), eq(UserAccount.class))).thenReturn(false);

    assertThatThrownBy(() -> service.markSeen("gone", "scan-sell")).isInstanceOf(AuthenticationException.class);
    verify(authCache, never()).evictUser(any());
  }
}
