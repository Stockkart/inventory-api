package com.inventory.resource.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One section of the broker course, for create (POST) and full replace (PUT). On PUT {@code active}
 * and {@code lessons} are required; a lesson or question without an {@code id} gets a new one, and
 * one with an id keeps it so brokers' progress survives the edit.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpsertBrokerCourseSectionRequest {

  private String title;
  private String description;
  private Boolean active;
  private List<LessonRequest> lessons;
  private QuizRequest quiz;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class LessonRequest {
    private String id;
    private String title;
    private String description;
    private Integer durationSec;
    /** Null (or no sources and no poster) saves the lesson as a draft that brokers do not see. */
    private MediaRequest media;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MediaRequest {
    private List<SourceRequest> sources;
    private String posterUrl;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SourceRequest {
    private String url;
    private Integer height;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuizRequest {
    private List<QuestionRequest> questions;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuestionRequest {
    private String id;
    private String text;
    private List<String> options;
    private Integer correctIndex;
  }
}
