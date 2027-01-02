package com.inventory.resource.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The course as one broker sees it: only active sections and lessons that have a video, with the
 * broker's own ticks and quiz results. No type here has a field for the right answer.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerCourseResponse {

  private List<SectionResponse> sections;
  private TotalsResponse totals;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SectionResponse {
    private String id;
    private String title;
    private String description;
    private List<LessonResponse> lessons;
    private QuizResponse quiz;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class LessonResponse {
    private String id;
    private String title;
    private String description;
    private Integer durationSec;
    private BrokerCourseSectionResponse.MediaResponse media;
    private boolean watched;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuizResponse {
    private List<QuestionResponse> questions;
    /** The broker's latest attempt; null when the quiz was never taken. */
    private ResultResponse result;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuestionResponse {
    private String id;
    private String text;
    private List<String> options;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ResultResponse {
    private int score;
    private int total;
    private int attempts;
    private Instant lastAttemptAt;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class TotalsResponse {
    private int lessons;
    private int watched;
  }
}
