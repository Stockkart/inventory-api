package com.inventory.resource.domain.repository;

import static org.springframework.data.mongodb.core.query.Criteria.where;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/**
 * Implementation of {@link BrokerCourseProgressRepositoryCustom}. Named so Spring Data wires it
 * into {@link BrokerCourseProgressRepository} as a repository fragment.
 */
@RequiredArgsConstructor
public class BrokerCourseProgressRepositoryImpl implements BrokerCourseProgressRepositoryCustom {

  private final MongoTemplate mongoTemplate;

  @Override
  public void markLessonWatched(String brokerId, String lessonId, Instant now) {
    String field = "lessons." + lessonId;
    Query notYetWatched = new Query(where("brokerId").is(brokerId).and(field).exists(false));
    Update tick = new Update().set(field + ".watchedAt", now).set("updatedAt", now);

    // The usual case first: the broker's document exists and the lesson is not ticked yet.
    if (mongoTemplate.updateFirst(notYetWatched, tick, BrokerCourseProgress.class).getMatchedCount() > 0) {
      return;
    }
    if (mongoTemplate.exists(new Query(where("brokerId").is(brokerId)), BrokerCourseProgress.class)) {
      return; // already ticked: the first watchedAt stays
    }
    try {
      mongoTemplate.upsert(notYetWatched, tick, BrokerCourseProgress.class);
    } catch (DuplicateKeyException e) {
      // Another tab created the broker's document at the same moment (unique brokerId): tick in it.
      mongoTemplate.updateFirst(notYetWatched, tick, BrokerCourseProgress.class);
    }
  }

  @Override
  public BrokerCourseProgress recordQuizAttempt(
      String brokerId, String sectionId, int score, int total, Instant now) {
    String field = "quizzes." + sectionId;
    Query byBroker = new Query(where("brokerId").is(brokerId));
    Update attempt = new Update()
        .set(field + ".score", score)
        .set(field + ".total", total)
        .set(field + ".lastAttemptAt", now)
        .inc(field + ".attempts", 1)
        .set("updatedAt", now);
    FindAndModifyOptions options = FindAndModifyOptions.options().upsert(true).returnNew(true);
    try {
      return mongoTemplate.findAndModify(byBroker, attempt, options, BrokerCourseProgress.class);
    } catch (DuplicateKeyException e) {
      // Another tab created the broker's document at the same moment: the second try updates it.
      return mongoTemplate.findAndModify(byBroker, attempt, options, BrokerCourseProgress.class);
    }
  }
}
