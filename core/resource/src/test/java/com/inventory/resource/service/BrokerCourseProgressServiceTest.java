package com.inventory.resource.service;

import static com.inventory.resource.service.BrokerCourseTestFixtures.draft;
import static com.inventory.resource.service.BrokerCourseTestFixtures.lesson;
import static com.inventory.resource.service.BrokerCourseTestFixtures.question;
import static com.inventory.resource.service.BrokerCourseTestFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.LessonProgress;
import com.inventory.resource.domain.model.BrokerCourseProgress.QuizProgress;
import com.inventory.resource.domain.repository.BrokerCourseProgressRepository;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse.BrokerProgressResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse.QuizScoreResponse;
import com.inventory.user.api.BrokerContacts;
import com.inventory.user.api.BrokerContacts.BrokerContact;
import com.inventory.user.api.BrokerStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerCourseProgressServiceTest {

  private static final Instant RECENT = Instant.parse("2026-12-20T10:00:00Z");
  private static final Instant OLDER = Instant.parse("2026-12-10T10:00:00Z");

  @Mock private BrokerCourseSectionRepository sections;
  @Mock private BrokerCourseProgressRepository progress;
  @Mock private BrokerContacts brokerContacts;
  @InjectMocks private BrokerCourseProgressService service;

  private void theCourse() {
    when(sections.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
        section("s1", 1, true, List.of(lesson("l1"), draft("d1"), lesson("l2")), List.of(question("q1", 0))),
        section("s2", 2, false, List.of(lesson("l3")), List.of(question("q2", 1))),
        section("s3", 3, true, List.of(lesson("l4")), List.of()),
        section("s4", 4, true, List.of(lesson("l5")), List.of(question("q3", 1)))));
  }

  @Test
  void listsBrokersWithProgressNewestFirstWithTheirScores() {
    theCourse();
    when(progress.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
        BrokerCourseProgress.builder().brokerId("b1").updatedAt(RECENT)
            .lessons(Map.of("l1", new LessonProgress(OLDER), "l5", new LessonProgress(RECENT),
                "l3", new LessonProgress(OLDER), "deleted", new LessonProgress(OLDER)))
            .quizzes(Map.of("s4", new QuizProgress(1, 1, 2, RECENT), "s1", new QuizProgress(0, 1, 5, OLDER),
                "s2", new QuizProgress(1, 1, 1, OLDER), "deleted", new QuizProgress(1, 1, 1, OLDER)))
            .build(),
        BrokerCourseProgress.builder().brokerId("b2").updatedAt(OLDER)
            .lessons(Map.of("l2", new LessonProgress(OLDER))).build()));
    when(brokerContacts.findByIds(List.of("b1", "b2"))).thenReturn(List.of(
        new BrokerContact("b2", "Ravi", "ravi@example.com", BrokerStatus.PENDING),
        new BrokerContact("b1", "Asha", "asha@example.com", BrokerStatus.APPROVED)));

    BrokerCourseProgressResponse response = service.progress();

    // what brokers can see: l1, l2, l4, l5; quizzes of s1 and s4
    assertThat(response.getTotals().getLessons()).isEqualTo(4);
    assertThat(response.getTotals().getSectionsWithQuiz()).isEqualTo(2);
    assertThat(response.getBrokers()).extracting(BrokerProgressResponse::getBrokerId).containsExactly("b1", "b2");

    BrokerProgressResponse asha = response.getBrokers().get(0);
    assertThat(asha.getName()).isEqualTo("Asha");
    assertThat(asha.getEmail()).isEqualTo("asha@example.com");
    assertThat(asha.getStatus()).isEqualTo("APPROVED");
    assertThat(asha.getLessonsWatched()).isEqualTo(2);
    assertThat(asha.getQuizzesTaken()).isEqualTo(2);
    assertThat(asha.getLastActivityAt()).isEqualTo(RECENT);
    assertThat(asha.getQuizzes()).extracting(QuizScoreResponse::getSectionId).containsExactly("s1", "s4");
    QuizScoreResponse first = asha.getQuizzes().get(0);
    assertThat(first.getSectionTitle()).isEqualTo("Section s1");
    assertThat(first.getScore()).isZero();
    assertThat(first.getTotal()).isEqualTo(1);
    assertThat(first.getAttempts()).isEqualTo(5);
    assertThat(first.getLastAttemptAt()).isEqualTo(OLDER);

    BrokerProgressResponse ravi = response.getBrokers().get(1);
    assertThat(ravi.getStatus()).isEqualTo("PENDING");
    assertThat(ravi.getLessonsWatched()).isEqualTo(1);
    assertThat(ravi.getQuizzesTaken()).isZero();
    assertThat(ravi.getQuizzes()).isEmpty();
  }

  @Test
  void aBrokerThatNoLongerExistsIsListedWithoutAName() {
    theCourse();
    when(progress.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
        BrokerCourseProgress.builder().brokerId("gone").updatedAt(OLDER)
            .lessons(Map.of("l1", new LessonProgress(OLDER))).build()));
    when(brokerContacts.findByIds(List.of("gone"))).thenReturn(List.of());

    BrokerProgressResponse broker = service.progress().getBrokers().get(0);

    assertThat(broker.getBrokerId()).isEqualTo("gone");
    assertThat(broker.getName()).isNull();
    assertThat(broker.getEmail()).isNull();
    assertThat(broker.getStatus()).isNull();
    assertThat(broker.getLessonsWatched()).isEqualTo(1);
  }

  @Test
  void noProgressMeansAnEmptyListWithTheCourseTotals() {
    theCourse();
    when(progress.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of());
    when(brokerContacts.findByIds(List.of())).thenReturn(List.of());

    BrokerCourseProgressResponse response = service.progress();

    assertThat(response.getBrokers()).isEmpty();
    assertThat(response.getTotals().getLessons()).isEqualTo(4);
  }
}
