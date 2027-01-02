package com.inventory.resource.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.mongodb.client.result.UpdateResult;
import java.time.Instant;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class BrokerCourseProgressRepositoryImplTest {

  private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

  @Mock private MongoTemplate mongoTemplate;

  private BrokerCourseProgressRepositoryImpl repository;

  @BeforeEach
  void setUp() {
    repository = new BrokerCourseProgressRepositoryImpl(mongoTemplate);
  }

  private static UpdateResult matched(long count) {
    return UpdateResult.acknowledged(count, count, null);
  }

  @Test
  void aTickSetsOnlyThatLessonAndOnlyWhenItIsNotTickedYet() {
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class)))
        .thenReturn(matched(1));

    repository.markLessonWatched("b1", "l1", NOW);

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateFirst(query.capture(), update.capture(), eq(BrokerCourseProgress.class));
    assertThat(query.getValue().getQueryObject())
        .isEqualTo(new Document("brokerId", "b1").append("lessons.l1", new Document("$exists", false)));
    assertThat(update.getValue().getUpdateObject())
        .isEqualTo(new Document("$set", new Document("lessons.l1.watchedAt", NOW).append("updatedAt", NOW)));
    verify(mongoTemplate, never()).upsert(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class));
  }

  @Test
  void aLessonAlreadyTickedKeepsItsFirstTime() {
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class)))
        .thenReturn(matched(0));
    when(mongoTemplate.exists(any(Query.class), eq(BrokerCourseProgress.class))).thenReturn(true);

    repository.markLessonWatched("b1", "l1", NOW);

    verify(mongoTemplate, times(1)).updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class));
    verify(mongoTemplate, never()).upsert(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class));
  }

  @Test
  void theFirstTickCreatesTheBrokersDocument() {
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class)))
        .thenReturn(matched(0));
    when(mongoTemplate.exists(any(Query.class), eq(BrokerCourseProgress.class))).thenReturn(false);

    repository.markLessonWatched("b1", "l1", NOW);

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).upsert(query.capture(), any(Update.class), eq(BrokerCourseProgress.class));
    assertThat(query.getValue().getQueryObject().get("brokerId")).isEqualTo("b1");
  }

  @Test
  void twoTabsCreatingTheDocumentAtOnceBothTick() {
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class)))
        .thenReturn(matched(0), matched(1));
    when(mongoTemplate.exists(any(Query.class), eq(BrokerCourseProgress.class))).thenReturn(false);
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class)))
        .thenThrow(new DuplicateKeyException("uniq_brokerId"));

    repository.markLessonWatched("b1", "l2", NOW);

    verify(mongoTemplate, times(2)).updateFirst(any(Query.class), any(Update.class), eq(BrokerCourseProgress.class));
  }

  @Test
  void aQuizAttemptStoresTheLatestScoreAndCountsTheAttempt() {
    BrokerCourseProgress after = BrokerCourseProgress.builder().brokerId("b1").build();
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(BrokerCourseProgress.class))).thenReturn(after);

    assertThat(repository.recordQuizAttempt("b1", "s1", 3, 5, NOW)).isSameAs(after);

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    ArgumentCaptor<FindAndModifyOptions> options = ArgumentCaptor.forClass(FindAndModifyOptions.class);
    verify(mongoTemplate).findAndModify(query.capture(), update.capture(), options.capture(),
        eq(BrokerCourseProgress.class));
    assertThat(query.getValue().getQueryObject()).isEqualTo(new Document("brokerId", "b1"));
    assertThat(update.getValue().getUpdateObject()).isEqualTo(
        new Document("$set", new Document("quizzes.s1.score", 3).append("quizzes.s1.total", 5)
            .append("quizzes.s1.lastAttemptAt", NOW).append("updatedAt", NOW))
            .append("$inc", new Document("quizzes.s1.attempts", 1)));
    assertThat(options.getValue().isUpsert()).isTrue();
    assertThat(options.getValue().isReturnNew()).isTrue();
  }

  @Test
  void aQuizAttemptRacingTheFirstWriteIsTriedAgain() {
    BrokerCourseProgress after = BrokerCourseProgress.builder().brokerId("b1").build();
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(BrokerCourseProgress.class)))
        .thenThrow(new DuplicateKeyException("uniq_brokerId"))
        .thenReturn(after);

    assertThat(repository.recordQuizAttempt("b1", "s1", 3, 5, NOW)).isSameAs(after);
  }
}
