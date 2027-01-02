package com.inventory.resource.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.QuizProgress;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.model.BrokerCourseSection.Lesson;
import com.inventory.resource.domain.repository.BrokerCourseProgressRepository;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.mapper.BrokerCourseMapper;
import com.inventory.resource.rest.dto.request.SubmitBrokerCourseQuizRequest;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse.QuestionResult;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse.LessonResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse.QuizResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse.SectionResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse.TotalsResponse;
import com.inventory.resource.utils.BrokerCourseQuizUtils;
import com.inventory.resource.utils.BrokerCourseVisibility;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The course as a signed-in broker uses it ({@code /api/v1/broker/course}). Nothing is locked: any
 * broker status may watch, and no lesson or quiz waits on another.
 */
@Service
public class BrokerCourseService {

  private final BrokerCourseSectionRepository sections;
  private final BrokerCourseProgressRepository progress;
  private final BrokerCourseMapper mapper;
  private final Clock clock;

  @Autowired
  public BrokerCourseService(
      BrokerCourseSectionRepository sections,
      BrokerCourseProgressRepository progress,
      BrokerCourseMapper mapper) {
    this(sections, progress, mapper, Clock.systemUTC());
  }

  BrokerCourseService(
      BrokerCourseSectionRepository sections,
      BrokerCourseProgressRepository progress,
      BrokerCourseMapper mapper,
      Clock clock) {
    this.sections = sections;
    this.progress = progress;
    this.mapper = mapper;
    this.clock = clock;
  }

  /** Active sections with their lessons that have a video, plus the broker's ticks and quiz results. */
  public BrokerCourseResponse course(String brokerId) {
    requireBroker(brokerId);
    BrokerCourseProgress mine = progress.findFirstByBrokerId(brokerId).orElse(null);
    Map<String, ?> watchedLessons = mine == null || mine.getLessons() == null ? Map.of() : mine.getLessons();
    Map<String, QuizProgress> quizzes = mine == null || mine.getQuizzes() == null ? Map.of() : mine.getQuizzes();

    List<SectionResponse> out = new ArrayList<>();
    int lessonCount = 0;
    int watchedCount = 0;
    for (BrokerCourseSection section : visibleSections()) {
      List<LessonResponse> lessons = new ArrayList<>();
      for (Lesson lesson : BrokerCourseVisibility.visibleLessons(section)) {
        LessonResponse response = mapper.toBrokerLesson(lesson);
        response.setWatched(watchedLessons.containsKey(lesson.getId()));
        lessons.add(response);
        lessonCount++;
        if (response.isWatched()) {
          watchedCount++;
        }
      }
      boolean hasQuiz = BrokerCourseVisibility.hasQuiz(section);
      QuizResponse quiz = QuizResponse.builder()
          .questions(hasQuiz
              ? section.getQuiz().getQuestions().stream().map(mapper::toBrokerQuestion).toList()
              : List.of())
          .result(hasQuiz ? mapper.toResult(quizzes.get(section.getId())) : null)
          .build();
      out.add(SectionResponse.builder()
          .id(section.getId())
          .title(section.getTitle())
          .description(section.getDescription())
          .lessons(lessons)
          .quiz(quiz)
          .build());
    }
    return BrokerCourseResponse.builder()
        .sections(out)
        .totals(TotalsResponse.builder().lessons(lessonCount).watched(watchedCount).build())
        .build();
  }

  /** Ticks a lesson the broker can see. Ticking it again changes nothing. */
  public void markLessonWatched(String brokerId, String lessonId) {
    requireBroker(brokerId);
    // The stored id is used from here on, never the path value: it becomes a field name.
    String storedId = visibleSections().stream()
        .flatMap(section -> BrokerCourseVisibility.visibleLessons(section).stream())
        .map(Lesson::getId)
        .filter(id -> id.equals(lessonId))
        .findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("Course lesson", "id", lessonId));
    progress.markLessonWatched(brokerId, storedId, clock.instant());
  }

  /** Marks the answers and stores this attempt's score over the previous one. Retries are unlimited. */
  public BrokerCourseQuizResultResponse submitQuiz(
      String brokerId, String sectionId, SubmitBrokerCourseQuizRequest request) {
    requireBroker(brokerId);
    BrokerCourseSection section = visibleSections().stream()
        .filter(s -> s.getId().equals(sectionId))
        .findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("Course section", "id", sectionId));
    if (!BrokerCourseVisibility.hasQuiz(section)) {
      throw new ValidationException("This section has no quiz");
    }
    List<QuestionResult> results = BrokerCourseQuizUtils.mark(
        section.getQuiz().getQuestions(), request == null ? null : request.getAnswers());
    int score = BrokerCourseQuizUtils.score(results);
    Instant now = clock.instant();

    BrokerCourseProgress saved =
        progress.recordQuizAttempt(brokerId, section.getId(), score, results.size(), now);
    QuizProgress stored = saved == null || saved.getQuizzes() == null
        ? null : saved.getQuizzes().get(section.getId());
    return BrokerCourseQuizResultResponse.builder()
        .score(score)
        .total(results.size())
        .attempts(stored == null ? 1 : stored.getAttempts())
        .lastAttemptAt(now)
        .questions(results)
        .build();
  }

  private List<BrokerCourseSection> visibleSections() {
    return BrokerCourseVisibility.visibleSections(sections.findAllByOrderBySortOrderAscIdAsc());
  }

  private static void requireBroker(String brokerId) {
    if (brokerId == null || brokerId.isBlank()) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Broker sign-in required");
    }
  }
}
