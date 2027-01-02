package com.inventory.resource.service;

import static com.inventory.resource.service.BrokerCourseTestFixtures.draft;
import static com.inventory.resource.service.BrokerCourseTestFixtures.lesson;
import static com.inventory.resource.service.BrokerCourseTestFixtures.question;
import static com.inventory.resource.service.BrokerCourseTestFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.LessonProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.QuizProgress;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.repository.BrokerCourseProgressRepository;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.mapper.BrokerCourseMapper;
import com.inventory.resource.rest.dto.request.SubmitBrokerCourseQuizRequest;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerCourseServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
  private static final Instant EARLIER = Instant.parse("2026-12-18T09:00:00Z");
  private static final String BROKER = "broker-1";

  @Mock private BrokerCourseSectionRepository sections;
  @Mock private BrokerCourseProgressRepository progress;

  private BrokerCourseService service;

  @BeforeEach
  void setUp() {
    service = new BrokerCourseService(sections, progress, Mappers.getMapper(BrokerCourseMapper.class),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  /** s1: two videos, a draft and a quiz. s2: inactive. s3: only a draft. s4: one video, no quiz. */
  private void theCourse() {
    when(sections.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
        section("s1", 1, true, List.of(lesson("l1"), draft("d1"), lesson("l2")),
            List.of(question("q1", 0), question("q2", 2))),
        section("s2", 2, false, List.of(lesson("l3")), List.of(question("q3", 1))),
        section("s3", 3, true, List.of(draft("d2")), List.of(question("q4", 1))),
        section("s4", 4, true, List.of(lesson("l4")), List.of())));
  }

  private void progressIs(BrokerCourseProgress stored) {
    when(progress.findFirstByBrokerId(BROKER)).thenReturn(Optional.ofNullable(stored));
  }

  @Test
  void aBrokerSeesOnlyActiveSectionsAndLessonsWithAVideo() {
    theCourse();
    progressIs(null);

    BrokerCourseResponse course = service.course(BROKER);

    assertThat(course.getSections()).extracting(BrokerCourseResponse.SectionResponse::getId)
        .containsExactly("s1", "s4");
    assertThat(course.getSections().get(0).getLessons())
        .extracting(BrokerCourseResponse.LessonResponse::getId).containsExactly("l1", "l2");
    BrokerCourseResponse.LessonResponse first = course.getSections().get(0).getLessons().get(0);
    assertThat(first.getTitle()).isEqualTo("Lesson l1");
    assertThat(first.getDurationSec()).isEqualTo(240);
    assertThat(first.getMedia().getSources()).hasSize(2);
    assertThat(first.getMedia().getSources().get(0).getHeight()).isEqualTo(1080);
    assertThat(first.getMedia().getPosterUrl()).endsWith("l1.jpg");
    assertThat(first.isWatched()).isFalse();
    assertThat(course.getTotals().getLessons()).isEqualTo(3);
    assertThat(course.getTotals().getWatched()).isZero();
  }

  @Test
  void anInactiveSectionIsHiddenEvenWhenItHasVideos() {
    when(sections.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
        section("s2", 1, false, List.of(lesson("l3")), List.of())));
    progressIs(null);

    BrokerCourseResponse course = service.course(BROKER);

    assertThat(course.getSections()).isEmpty();
    assertThat(course.getTotals().getLessons()).isZero();
  }

  @Test
  void aSectionWithoutAnyVisibleLessonIsHidden() {
    BrokerCourseSection emptySources = section("s5", 2, true, List.of(lesson("l5")), List.of());
    emptySources.getLessons().get(0).getMedia().getSources().clear();
    when(sections.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
        section("s3", 1, true, List.of(draft("d2")), List.of(question("q4", 1))),
        emptySources,
        section("s6", 3, true, List.of(), List.of())));
    progressIs(null);

    assertThat(service.course(BROKER).getSections()).isEmpty();
  }

  @Test
  void theRightAnswerIsNeverInTheBrokersCourse() throws Exception {
    theCourse();
    progressIs(BrokerCourseProgress.builder().brokerId(BROKER)
        .quizzes(Map.of("s1", new QuizProgress(1, 2, 3, EARLIER))).build());
    ObjectMapper json = JsonMapper.builder().findAndAddModules().build();

    String body = json.writeValueAsString(service.course(BROKER));

    assertThat(body).doesNotContain("correctIndex").doesNotContain("\"correct\"");
    JsonNode question = json.readTree(body).at("/sections/0/quiz/questions/0");
    assertThat(question.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "text", "options");
    assertThat(question.get("options")).hasSize(3);
  }

  @Test
  void ticksAndTheLatestQuizResultComeFromTheBrokersProgress() {
    theCourse();
    Map<String, LessonProgress> watched = new HashMap<>();
    watched.put("l2", new LessonProgress(EARLIER));
    watched.put("l3", new LessonProgress(EARLIER)); // in the inactive section: not counted
    watched.put("gone", new LessonProgress(EARLIER));
    progressIs(BrokerCourseProgress.builder().brokerId(BROKER).lessons(watched)
        .quizzes(Map.of("s1", new QuizProgress(1, 2, 3, EARLIER))).build());

    BrokerCourseResponse course = service.course(BROKER);

    assertThat(course.getSections().get(0).getLessons())
        .extracting(BrokerCourseResponse.LessonResponse::isWatched).containsExactly(false, true);
    assertThat(course.getTotals().getLessons()).isEqualTo(3);
    assertThat(course.getTotals().getWatched()).isEqualTo(1);
    BrokerCourseResponse.ResultResponse result = course.getSections().get(0).getQuiz().getResult();
    assertThat(result.getScore()).isEqualTo(1);
    assertThat(result.getTotal()).isEqualTo(2);
    assertThat(result.getAttempts()).isEqualTo(3);
    assertThat(result.getLastAttemptAt()).isEqualTo(EARLIER);
    // no quiz in s4: an empty question list and no result
    assertThat(course.getSections().get(1).getQuiz().getQuestions()).isEmpty();
    assertThat(course.getSections().get(1).getQuiz().getResult()).isNull();
  }

  @Test
  void aQuizNeverTakenHasNoResult() {
    theCourse();
    progressIs(BrokerCourseProgress.builder().brokerId(BROKER).build());

    assertThat(service.course(BROKER).getSections().get(0).getQuiz().getResult()).isNull();
  }

  @Test
  void watchingAVisibleLessonTicksItForTheBroker() {
    theCourse();

    service.markLessonWatched(BROKER, "l2");

    verify(progress).markLessonWatched(BROKER, "l2", NOW);
  }

  @Test
  void aLessonTheBrokerCannotSeeIsNotFound() {
    theCourse();

    for (String hidden : List.of("d1", "l3", "d2", "nope", "l1.watchedAt")) {
      assertThatThrownBy(() -> service.markLessonWatched(BROKER, hidden))
          .isInstanceOf(ResourceNotFoundException.class);
    }
    verify(progress, never()).markLessonWatched(any(), any(), any());
  }

  @Test
  void aSubmittedQuizIsMarkedAndTheLatestScoreStored() {
    theCourse();
    when(progress.recordQuizAttempt(BROKER, "s1", 1, 2, NOW)).thenReturn(
        BrokerCourseProgress.builder().brokerId(BROKER)
            .quizzes(Map.of("s1", new QuizProgress(1, 2, 4, NOW))).build());

    BrokerCourseQuizResultResponse result = service.submitQuiz(BROKER, "s1",
        new SubmitBrokerCourseQuizRequest(Map.of("q1", 0, "q2", 1)));

    assertThat(result.getScore()).isEqualTo(1);
    assertThat(result.getTotal()).isEqualTo(2);
    assertThat(result.getAttempts()).isEqualTo(4);
    assertThat(result.getLastAttemptAt()).isEqualTo(NOW);
    assertThat(result.getQuestions()).extracting(BrokerCourseQuizResultResponse.QuestionResult::getId)
        .containsExactly("q1", "q2");
    assertThat(result.getQuestions().get(1).getCorrectIndex()).isEqualTo(2);
    assertThat(result.getQuestions().get(1).getChosenIndex()).isEqualTo(1);
    assertThat(result.getQuestions().get(1).isCorrect()).isFalse();
  }

  @Test
  void aQuizSentWithoutAnswersScoresZero() {
    theCourse();
    when(progress.recordQuizAttempt(BROKER, "s1", 0, 2, NOW)).thenReturn(null);

    BrokerCourseQuizResultResponse result = service.submitQuiz(BROKER, "s1", null);

    assertThat(result.getScore()).isZero();
    assertThat(result.getAttempts()).isEqualTo(1);
    assertThat(result.getQuestions()).allMatch(q -> q.getChosenIndex() == null && !q.isCorrect());
  }

  @Test
  void aSectionWithoutAQuizRefusesAnswers() {
    theCourse();

    assertThatThrownBy(() -> service.submitQuiz(BROKER, "s4", new SubmitBrokerCourseQuizRequest(Map.of())))
        .isInstanceOf(ValidationException.class).hasMessageContaining("no quiz");
    verify(progress, never()).recordQuizAttempt(any(), any(), anyInt(), anyInt(), any());
  }

  @Test
  void theQuizOfAHiddenSectionIsNotFound() {
    theCourse();

    for (String hidden : List.of("s2", "s3", "nope")) {
      assertThatThrownBy(() -> service.submitQuiz(BROKER, hidden, new SubmitBrokerCourseQuizRequest(Map.of())))
          .isInstanceOf(ResourceNotFoundException.class);
    }
  }

  @Test
  void noBrokerIdMeansNotSignedIn() {
    assertThatThrownBy(() -> service.course(null)).isInstanceOf(AuthenticationException.class);
    assertThatThrownBy(() -> service.markLessonWatched(" ", "l1")).isInstanceOf(AuthenticationException.class);
    assertThatThrownBy(() -> service.submitQuiz(null, "s1", null)).isInstanceOf(AuthenticationException.class);
  }
}
