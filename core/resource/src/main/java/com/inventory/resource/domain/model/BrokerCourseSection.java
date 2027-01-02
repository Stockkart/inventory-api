package com.inventory.resource.domain.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One section of the broker course: short videos in the order shown, then an optional quiz. Global
 * (not shop-owned). Not the per-sale "broker training" bonus in core/plan.
 *
 * <p>Brokers see a section only when it is {@link #active} and has at least one lesson with media.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerCourseSection.COLLECTION)
public class BrokerCourseSection {

  public static final String COLLECTION = "broker_course_sections";

  @Id
  private String id;

  private String title;

  private String description;

  /** Sections are shown lowest first. */
  private int sortOrder;

  @Builder.Default
  private boolean active = true;

  /** The order of the list is the order shown. */
  @Builder.Default
  private List<Lesson> lessons = new ArrayList<>();

  /** Never null after a save; a section without a quiz has no questions. */
  @Builder.Default
  private Quiz quiz = new Quiz();

  private Instant createdAt;
  private Instant updatedAt;

  /** Platform admin who last saved it. */
  private String updatedByAdminId;

  /** One video. {@link #id} is the key of the broker's progress, so it survives edits. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Lesson {
    private String id;
    private String title;
    private String description;
    private Integer durationSec;
    /** Null while the lesson is a draft; brokers do not see a lesson without media. */
    private Media media;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Media {
    /** The same video at different heights, largest first. */
    @Builder.Default
    private List<Source> sources = new ArrayList<>();

    private String posterUrl;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Source {
    private String url;
    private Integer height;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Quiz {
    @Builder.Default
    private List<Question> questions = new ArrayList<>();
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Question {
    private String id;
    private String text;
    @Builder.Default
    private List<String> options = new ArrayList<>();
    /** Position of the right answer in {@link #options}. Never sent to brokers before they answer. */
    private int correctIndex;
  }
}
