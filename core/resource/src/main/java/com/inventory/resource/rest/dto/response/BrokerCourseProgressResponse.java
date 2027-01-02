package com.inventory.resource.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Every broker with course progress, for platform admins; newest activity first. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerCourseProgressResponse {

  private TotalsResponse totals;
  private List<BrokerProgressResponse> brokers;

  /** What a broker can see today: lessons with a video in active sections, and those sections' quizzes. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class TotalsResponse {
    private int lessons;
    private int sectionsWithQuiz;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class BrokerProgressResponse {
    private String brokerId;
    /** Name, email and status are null when the broker account no longer exists. */
    private String name;
    private String email;
    private String status;
    private int lessonsWatched;
    private int quizzesTaken;
    private List<QuizScoreResponse> quizzes;
    private Instant lastActivityAt;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuizScoreResponse {
    private String sectionId;
    private String sectionTitle;
    private int score;
    private int total;
    private int attempts;
    private Instant lastAttemptAt;
  }
}
