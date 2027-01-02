package com.inventory.resource.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The marked quiz a broker just submitted; the right answers are shown only here, after answering. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerCourseQuizResultResponse {

  private int score;
  private int total;
  private int attempts;
  private Instant lastAttemptAt;
  private List<QuestionResult> questions;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QuestionResult {
    private String id;
    private int correctIndex;
    /** Null when the question was not answered (counts as wrong). */
    private Integer chosenIndex;
    private boolean correct;
  }
}
