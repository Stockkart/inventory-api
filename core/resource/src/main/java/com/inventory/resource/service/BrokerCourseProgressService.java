package com.inventory.resource.service;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.QuizProgress;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.model.BrokerCourseSection.Lesson;
import com.inventory.resource.domain.repository.BrokerCourseProgressRepository;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse.BrokerProgressResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse.QuizScoreResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse.TotalsResponse;
import com.inventory.resource.utils.BrokerCourseVisibility;
import com.inventory.user.api.BrokerContacts;
import com.inventory.user.api.BrokerContacts.BrokerContact;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Each broker's course progress for platform admins ({@code /api/v1/admin/broker-course/progress}).
 * Counts follow what brokers can see today, so "watched n of m" always has n ≤ m: ticks on lessons
 * and scores of sections that were later removed, switched off or left without a video are not counted.
 */
@Service
public class BrokerCourseProgressService {

  @Autowired
  private BrokerCourseSectionRepository sections;
  @Autowired
  private BrokerCourseProgressRepository progress;
  @Autowired
  private BrokerContacts brokerContacts;

  public BrokerCourseProgressResponse progress() {
    List<BrokerCourseSection> visible =
        BrokerCourseVisibility.visibleSections(sections.findAllByOrderBySortOrderAscIdAsc());
    Set<String> lessonIds = new HashSet<>();
    visible.forEach(section ->
        BrokerCourseVisibility.visibleLessons(section).stream().map(Lesson::getId).forEach(lessonIds::add));
    List<BrokerCourseSection> withQuiz = visible.stream().filter(BrokerCourseVisibility::hasQuiz).toList();

    List<BrokerCourseProgress> all = progress.findAllByOrderByUpdatedAtDesc();
    Map<String, BrokerContact> contacts = new HashMap<>();
    brokerContacts.findByIds(all.stream().map(BrokerCourseProgress::getBrokerId).toList())
        .forEach(contact -> contacts.put(contact.brokerId(), contact));

    List<BrokerProgressResponse> brokers = new ArrayList<>();
    for (BrokerCourseProgress one : all) {
      Map<String, ?> watched = one.getLessons() == null ? Map.of() : one.getLessons();
      Map<String, QuizProgress> taken = one.getQuizzes() == null ? Map.of() : one.getQuizzes();
      List<QuizScoreResponse> quizzes = new ArrayList<>();
      for (BrokerCourseSection section : withQuiz) {
        QuizProgress quiz = taken.get(section.getId());
        if (quiz != null) {
          quizzes.add(QuizScoreResponse.builder()
              .sectionId(section.getId())
              .sectionTitle(section.getTitle())
              .score(quiz.getScore())
              .total(quiz.getTotal())
              .attempts(quiz.getAttempts())
              .lastAttemptAt(quiz.getLastAttemptAt())
              .build());
        }
      }
      BrokerContact contact = contacts.get(one.getBrokerId());
      brokers.add(BrokerProgressResponse.builder()
          .brokerId(one.getBrokerId())
          .name(contact == null ? null : contact.name())
          .email(contact == null ? null : contact.email())
          .status(contact == null || contact.status() == null ? null : contact.status().name())
          .lessonsWatched((int) watched.keySet().stream().filter(lessonIds::contains).count())
          .quizzesTaken(quizzes.size())
          .quizzes(quizzes)
          .lastActivityAt(one.getUpdatedAt())
          .build());
    }
    return BrokerCourseProgressResponse.builder()
        .totals(TotalsResponse.builder().lessons(lessonIds.size()).sectionsWithQuiz(withQuiz.size()).build())
        .brokers(brokers)
        .build();
  }
}
