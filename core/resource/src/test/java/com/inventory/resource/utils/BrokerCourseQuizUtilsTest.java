package com.inventory.resource.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.resource.domain.model.BrokerCourseSection.Question;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse.QuestionResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BrokerCourseQuizUtilsTest {

  private static final List<Question> QUIZ = List.of(
      question("q1", 0, 2), question("q2", 1, 4), question("q3", 3, 4));

  private static Question question(String id, int correctIndex, int options) {
    return Question.builder().id(id).text(id).correctIndex(correctIndex)
        .options(List.of("a", "b", "c", "d").subList(0, options)).build();
  }

  @Test
  void everyRightAnswerScoresOne() {
    List<QuestionResult> results = BrokerCourseQuizUtils.mark(QUIZ, Map.of("q1", 0, "q2", 1, "q3", 3));

    assertThat(BrokerCourseQuizUtils.score(results)).isEqualTo(3);
    assertThat(results).allMatch(QuestionResult::isCorrect);
    assertThat(results).extracting(QuestionResult::getId).containsExactly("q1", "q2", "q3");
    assertThat(results).extracting(QuestionResult::getCorrectIndex).containsExactly(0, 1, 3);
    assertThat(results).extracting(QuestionResult::getChosenIndex).containsExactly(0, 1, 3);
  }

  @Test
  void aWrongAnswerIsReportedWithWhatWasChosen() {
    List<QuestionResult> results = BrokerCourseQuizUtils.mark(QUIZ, Map.of("q1", 1, "q2", 1, "q3", 0));

    assertThat(BrokerCourseQuizUtils.score(results)).isEqualTo(1);
    assertThat(results).extracting(QuestionResult::isCorrect).containsExactly(false, true, false);
    assertThat(results).extracting(QuestionResult::getChosenIndex).containsExactly(1, 1, 0);
  }

  @Test
  void anUnansweredQuestionIsWrongWithNoChoice() {
    Map<String, Integer> answers = new HashMap<>();
    answers.put("q1", 0);
    answers.put("q2", null);

    List<QuestionResult> results = BrokerCourseQuizUtils.mark(QUIZ, answers);

    assertThat(BrokerCourseQuizUtils.score(results)).isEqualTo(1);
    assertThat(results).extracting(QuestionResult::getChosenIndex).containsExactly(0, null, null);
    assertThat(results).extracting(QuestionResult::isCorrect).containsExactly(true, false, false);
  }

  @Test
  void noAnswersAtAllScoresZeroOutOfEveryQuestion() {
    assertThat(BrokerCourseQuizUtils.score(BrokerCourseQuizUtils.mark(QUIZ, null))).isZero();
    assertThat(BrokerCourseQuizUtils.mark(QUIZ, Map.of())).hasSize(3).noneMatch(QuestionResult::isCorrect);
  }

  @Test
  void aChoiceThatIsNotAnOptionCountsAsUnanswered() {
    List<QuestionResult> results = BrokerCourseQuizUtils.mark(QUIZ, Map.of("q1", 2, "q2", -1, "q3", 4));

    assertThat(BrokerCourseQuizUtils.score(results)).isZero();
    assertThat(results).extracting(QuestionResult::getChosenIndex).containsExactly(null, null, null);
  }

  @Test
  void answersToQuestionsTheQuizDoesNotHaveAreIgnored() {
    List<QuestionResult> results = BrokerCourseQuizUtils.mark(QUIZ, Map.of("q1", 0, "removed", 0));

    assertThat(results).hasSize(3);
    assertThat(BrokerCourseQuizUtils.score(results)).isEqualTo(1);
  }

  @Test
  void aQuizWithoutQuestionsHasNoResults() {
    assertThat(BrokerCourseQuizUtils.mark(null, Map.of("q1", 0))).isEmpty();
    assertThat(BrokerCourseQuizUtils.mark(List.of(), Map.of("q1", 0))).isEmpty();
  }
}
