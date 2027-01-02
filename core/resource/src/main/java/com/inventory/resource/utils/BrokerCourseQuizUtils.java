package com.inventory.resource.utils;

import com.inventory.resource.domain.model.BrokerCourseSection.Question;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse.QuestionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Marks a broker's quiz answers. */
public final class BrokerCourseQuizUtils {

  private BrokerCourseQuizUtils() {}

  /**
   * One result per question, in the quiz's order. A question with no answer, or an answer that is
   * not one of its options, is wrong and reported with a null {@code chosenIndex}. Answers to
   * questions the quiz does not have (it was edited while the broker's page was open) are ignored.
   */
  public static List<QuestionResult> mark(List<Question> questions, Map<String, Integer> answers) {
    List<QuestionResult> results = new ArrayList<>();
    if (questions == null) {
      return results;
    }
    for (Question question : questions) {
      Integer chosen = answers == null ? null : answers.get(question.getId());
      int optionCount = question.getOptions() == null ? 0 : question.getOptions().size();
      if (chosen != null && (chosen < 0 || chosen >= optionCount)) {
        chosen = null;
      }
      results.add(QuestionResult.builder()
          .id(question.getId())
          .correctIndex(question.getCorrectIndex())
          .chosenIndex(chosen)
          .correct(chosen != null && chosen == question.getCorrectIndex())
          .build());
    }
    return results;
  }

  public static int score(List<QuestionResult> results) {
    return (int) results.stream().filter(QuestionResult::isCorrect).count();
  }
}
