package com.inventory.resource.domain.repository;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import java.time.Instant;

/**
 * Progress writes as single-document updates on one map key. Implemented by {@link
 * BrokerCourseProgressRepositoryImpl}, which Spring Data picks up by naming convention.
 *
 * <p>Lesson and section ids become field names here: pass only ids that were read back from a
 * stored section (they are checked on save to hold no '.' or '$').
 */
public interface BrokerCourseProgressRepositoryCustom {

  /** Ticks the lesson for the broker. A lesson already ticked keeps its first {@code watchedAt}. */
  void markLessonWatched(String brokerId, String lessonId, Instant now);

  /**
   * Stores the latest attempt's score and adds one to the attempt count.
   *
   * @return the broker's progress after the write
   */
  BrokerCourseProgress recordQuizAttempt(String brokerId, String sectionId, int score, int total, Instant now);
}
