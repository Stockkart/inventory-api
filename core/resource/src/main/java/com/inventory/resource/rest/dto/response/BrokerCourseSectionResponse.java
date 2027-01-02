package com.inventory.resource.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A whole course section for platform admins: drafts, the inactive flag and the right answers. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerCourseSectionResponse {

  private String id;
  private String title;
  private String description;
  private int sortOrder;
  private boolean active;
  private List<LessonResponse> lessons;
  private QuizResponse quiz;
  private Instant createdAt;
  private Instant updatedAt;
  private String updatedByAdminId;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class LessonResponse {
    private String id;
    private String title;
    private String description;
    private Integer durationSec;
    private MediaResponse media;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MediaResponse {
    private List<SourceResponse> sources;
    private String posterUrl;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SourceResponse {
    private String url;
    private Integer height;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuizResponse {
    private List<QuestionResponse> questions;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuestionResponse {
    private String id;
    private String text;
    private List<String> options;
    private int correctIndex;
  }
}
