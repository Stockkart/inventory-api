package com.inventory.resource.domain.model;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * What one broker has done in the course: one document per broker. {@code brokerId} is unique
 * through {@code BrokerCourseIndexMigration} (automatic index creation is off). Written only with
 * single-document updates on one map key, so two open tabs cannot undo each other's ticks.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerCourseProgress.COLLECTION)
public class BrokerCourseProgress {

  public static final String COLLECTION = "broker_course_progress";

  @Id
  private String id;

  private String brokerId;

  /** Lesson id → when it was first watched. */
  @Builder.Default
  private Map<String, LessonProgress> lessons = new LinkedHashMap<>();

  /** Section id → the latest quiz attempt. */
  @Builder.Default
  private Map<String, QuizProgress> quizzes = new LinkedHashMap<>();

  private Instant updatedAt;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class LessonProgress {
    private Instant watchedAt;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuizProgress {
    /** Right answers in the latest attempt. */
    private int score;
    /** Questions in the quiz at the latest attempt. */
    private int total;
    private int attempts;
    private Instant lastAttemptAt;
  }
}
