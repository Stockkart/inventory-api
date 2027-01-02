package com.inventory.resource.service;

import static com.inventory.resource.service.BrokerCourseTestFixtures.BASE;
import static com.inventory.resource.service.BrokerCourseTestFixtures.lesson;
import static com.inventory.resource.service.BrokerCourseTestFixtures.question;
import static com.inventory.resource.service.BrokerCourseTestFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.mapper.BrokerCourseMapper;
import com.inventory.resource.rest.dto.request.ReorderBrokerCourseRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.LessonRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuestionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuizRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.SourceRequest;
import com.inventory.resource.rest.dto.response.AdminBrokerCourseResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseSectionResponse;
import com.inventory.resource.validation.BrokerCourseValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerCourseAdminServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
  private static final Instant CREATED_AT = Instant.parse("2026-12-01T08:00:00Z");
  private static final String ADMIN = "admin-1";
  private static final String GENERATED_ID = "^[0-9a-f]{32}$";

  @Mock private BrokerCourseSectionRepository repository;
  @Mock private AuditService auditService;

  private BrokerCourseAdminService service;

  @BeforeEach
  void setUp() {
    service = new BrokerCourseAdminService(repository, Mappers.getMapper(BrokerCourseMapper.class),
        new BrokerCourseValidator(BASE), auditService, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private void savesAssignAnId() {
    when(repository.save(any(BrokerCourseSection.class))).thenAnswer(call -> {
      BrokerCourseSection section = call.getArgument(0);
      if (section.getId() == null) {
        section.setId("new-id");
      }
      return section;
    });
  }

  private static LessonRequest lessonRequest(String id, String title) {
    return LessonRequest.builder().id(id).title(title).durationSec(200)
        .media(MediaRequest.builder().sources(List.of(
            SourceRequest.builder().url(BASE + "uploads/x/v-720.mp4").height(720).build(),
            SourceRequest.builder().url(BASE + "uploads/x/v-1080.mp4").height(1080).build())).build())
        .build();
  }

  private static QuestionRequest questionRequest(String id, String text) {
    return QuestionRequest.builder().id(id).text(text).options(List.of(" Yes ", "No")).correctIndex(1).build();
  }

  private static UpsertBrokerCourseSectionRequest fullRequest(List<LessonRequest> lessons,
      List<QuestionRequest> questions) {
    return UpsertBrokerCourseSectionRequest.builder().title(" Selling plans ").description(" ")
        .active(true).lessons(lessons).quiz(QuizRequest.builder().questions(questions).build()).build();
  }

  private AuditEntry theAuditEntry() {
    ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(entry.capture());
    assertThat(entry.getValue().getActorUserId()).isEqualTo(ADMIN);
    assertThat(entry.getValue().getActorType()).isEqualTo(AuditUserType.ADMIN);
    assertThat(entry.getValue().getSource()).isEqualTo(AuditSource.ADMIN_UI);
    return entry.getValue();
  }

  @Test
  void listsEverySectionInOrderWithDraftsAndRightAnswers() {
    BrokerCourseSection hidden = section("s2", 2, false, List.of(BrokerCourseTestFixtures.draft("d1")),
        List.of(question("q1", 2)));
    when(repository.findAllByOrderBySortOrderAscIdAsc())
        .thenReturn(List.of(section("s1", 1, true, List.of(lesson("l1")), List.of()), hidden));

    AdminBrokerCourseResponse course = service.course();

    assertThat(course.getSections()).extracting(BrokerCourseSectionResponse::getId).containsExactly("s1", "s2");
    BrokerCourseSectionResponse second = course.getSections().get(1);
    assertThat(second.isActive()).isFalse();
    assertThat(second.getSortOrder()).isEqualTo(2);
    assertThat(second.getLessons().get(0).getMedia()).isNull();
    assertThat(second.getQuiz().getQuestions().get(0).getCorrectIndex()).isEqualTo(2);
    assertThat(course.getSections().get(0).getQuiz().getQuestions()).isEmpty();
  }

  @Test
  void aNewSectionGoesLastAndIsAudited() {
    when(repository.findAll()).thenReturn(List.of(
        section("s1", 1, true, List.of(), List.of()), section("s2", 7, true, List.of(), List.of())));
    savesAssignAnId();

    BrokerCourseSectionResponse created = service.create(
        UpsertBrokerCourseSectionRequest.builder().title(" Getting started ").build(), ADMIN);

    assertThat(created.getId()).isEqualTo("new-id");
    assertThat(created.getTitle()).isEqualTo("Getting started");
    assertThat(created.getSortOrder()).isEqualTo(8);
    assertThat(created.isActive()).isTrue();
    assertThat(created.getLessons()).isEmpty();
    assertThat(created.getQuiz().getQuestions()).isEmpty();
    assertThat(created.getCreatedAt()).isEqualTo(NOW);
    assertThat(created.getUpdatedAt()).isEqualTo(NOW);
    assertThat(created.getUpdatedByAdminId()).isEqualTo(ADMIN);
    AuditEntry audit = theAuditEntry();
    assertThat(audit.getAction()).isEqualTo("BROKER_COURSE_SECTION_CREATED");
    assertThat(audit.getTargetId()).isEqualTo("new-id");
    assertThat(audit.getBefore()).isNull();
    assertThat(audit.getAfter()).containsEntry("title", "Getting started");
  }

  @Test
  void theFirstSectionGetsPositionOneAndMayStartInactive() {
    when(repository.findAll()).thenReturn(List.of());
    savesAssignAnId();

    BrokerCourseSectionResponse created = service.create(
        UpsertBrokerCourseSectionRequest.builder().title("Draft").active(false)
            .lessons(List.of(lessonRequest(null, "Intro"))).build(), ADMIN);

    assertThat(created.getSortOrder()).isEqualTo(1);
    assertThat(created.isActive()).isFalse();
    assertThat(created.getLessons().get(0).getId()).matches(GENERATED_ID);
  }

  @Test
  void anInvalidSectionIsNeitherSavedNorAudited() {
    assertThatThrownBy(() -> service.create(UpsertBrokerCourseSectionRequest.builder().title(" ").build(), ADMIN))
        .isInstanceOf(ValidationException.class);

    verifyNoInteractions(repository, auditService);
  }

  @Test
  void aFullReplaceKeepsIdsThatWereSentAndMakesTheMissingOnes() {
    BrokerCourseSection stored = section("s1", 3, false, List.of(lesson("l1"), lesson("l2")),
        List.of(question("q1", 0)));
    stored.setCreatedAt(CREATED_AT);
    when(repository.findById("s1")).thenReturn(Optional.of(stored));
    savesAssignAnId();

    BrokerCourseSectionResponse saved = service.update("s1", fullRequest(
        List.of(lessonRequest(null, "Brand new"), lessonRequest("l2", " Renamed "), lessonRequest("", "Also new")),
        List.of(questionRequest("q1", "Edited?"), questionRequest(null, "Added?"))), ADMIN);

    assertThat(saved.getId()).isEqualTo("s1");
    assertThat(saved.getLessons()).hasSize(3);
    assertThat(saved.getLessons().get(1).getId()).isEqualTo("l2");
    assertThat(saved.getLessons().get(1).getTitle()).isEqualTo("Renamed");
    String first = saved.getLessons().get(0).getId();
    String third = saved.getLessons().get(2).getId();
    assertThat(first).matches(GENERATED_ID).isNotEqualTo(third);
    assertThat(third).matches(GENERATED_ID);
    assertThat(saved.getQuiz().getQuestions().get(0).getId()).isEqualTo("q1");
    assertThat(saved.getQuiz().getQuestions().get(0).getText()).isEqualTo("Edited?");
    assertThat(saved.getQuiz().getQuestions().get(0).getOptions()).containsExactly("Yes", "No");
    assertThat(saved.getQuiz().getQuestions().get(0).getCorrectIndex()).isEqualTo(1);
    assertThat(saved.getQuiz().getQuestions().get(1).getId()).matches(GENERATED_ID);
  }

  @Test
  void aFullReplaceKeepsThePositionAndCreationTimeAndReplacesTheRest() {
    BrokerCourseSection stored = section("s1", 3, false, List.of(lesson("l1"), lesson("l2")),
        List.of(question("q1", 0)));
    stored.setCreatedAt(CREATED_AT);
    when(repository.findById("s1")).thenReturn(Optional.of(stored));
    savesAssignAnId();

    BrokerCourseSectionResponse saved =
        service.update("s1", fullRequest(List.of(lessonRequest("l2", "Kept")), List.of()), ADMIN);

    assertThat(saved.getTitle()).isEqualTo("Selling plans");
    assertThat(saved.getDescription()).isNull();
    assertThat(saved.isActive()).isTrue();
    assertThat(saved.getSortOrder()).isEqualTo(3);
    assertThat(saved.getCreatedAt()).isEqualTo(CREATED_AT);
    assertThat(saved.getUpdatedAt()).isEqualTo(NOW);
    assertThat(saved.getUpdatedByAdminId()).isEqualTo(ADMIN);
    assertThat(saved.getLessons()).extracting(BrokerCourseSectionResponse.LessonResponse::getId)
        .containsExactly("l2");
    // largest file first, whatever order the admin sent
    assertThat(saved.getLessons().get(0).getMedia().getSources())
        .extracting(BrokerCourseSectionResponse.SourceResponse::getHeight).containsExactly(1080, 720);
    assertThat(saved.getQuiz().getQuestions()).isEmpty();
    AuditEntry audit = theAuditEntry();
    assertThat(audit.getAction()).isEqualTo("BROKER_COURSE_SECTION_UPDATED");
    assertThat(audit.getTargetId()).isEqualTo("s1");
    assertThat(audit.getBefore()).containsEntry("active", false).containsEntry("lessonIds", List.of("l1", "l2"));
    assertThat(audit.getAfter()).containsEntry("active", true).containsEntry("lessonIds", List.of("l2"));
  }

  @Test
  void mediaWithNoFilesIsStoredAsADraft() {
    when(repository.findById("s1")).thenReturn(Optional.of(section("s1", 1, true, List.of(), List.of())));
    savesAssignAnId();
    LessonRequest empty = LessonRequest.builder().title("Soon")
        .media(MediaRequest.builder().sources(List.of()).posterUrl("").build()).build();

    BrokerCourseSectionResponse saved = service.update("s1", fullRequest(List.of(empty), List.of()), ADMIN);

    assertThat(saved.getLessons().get(0).getMedia()).isNull();
  }

  @Test
  void aFullReplaceOfAnUnknownSectionIsNotFound() {
    when(repository.findById("nope")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.update("nope", fullRequest(List.of(), List.of()), ADMIN))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(repository, never()).save(any());
    verifyNoInteractions(auditService);
  }

  @Test
  void aFullReplaceWithoutActiveOrLessonsIsRefused() {
    when(repository.findById("s1")).thenReturn(Optional.of(section("s1", 1, true, List.of(lesson("l1")), List.of())));

    assertThatThrownBy(() -> service.update("s1",
        UpsertBrokerCourseSectionRequest.builder().title("Only a title").build(), ADMIN))
        .isInstanceOf(ValidationException.class);
    verify(repository, never()).save(any());
    verifyNoInteractions(auditService);
  }

  @Test
  void deletingASectionIsAudited() {
    BrokerCourseSection stored = section("s1", 1, true, List.of(lesson("l1")), List.of());
    when(repository.findById("s1")).thenReturn(Optional.of(stored));

    service.delete("s1", ADMIN);

    verify(repository).delete(stored);
    AuditEntry audit = theAuditEntry();
    assertThat(audit.getAction()).isEqualTo("BROKER_COURSE_SECTION_DELETED");
    assertThat(audit.getTargetId()).isEqualTo("s1");
    assertThat(audit.getBefore()).containsEntry("title", "Section s1");
    assertThat(audit.getAfter()).isNull();
  }

  @Test
  void deletingAnUnknownSectionIsNotFound() {
    when(repository.findById("nope")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.delete("nope", ADMIN)).isInstanceOf(ResourceNotFoundException.class);
    verify(repository, never()).delete(any());
    verifyNoInteractions(auditService);
  }

  private void threeSections() {
    when(repository.findAllByOrderBySortOrderAscIdAsc()).thenReturn(List.of(
        section("a", 1, true, List.of(), List.of()),
        section("b", 2, true, List.of(), List.of()),
        section("c", 3, true, List.of(), List.of())));
  }

  @Test
  @SuppressWarnings("unchecked")
  void aNewOrderRewritesThePositionsOfTheSectionsThatMoved() {
    threeSections();

    AdminBrokerCourseResponse course =
        service.reorder(new ReorderBrokerCourseRequest(List.of("c", "b", "a")), ADMIN);

    assertThat(course.getSections()).extracting(BrokerCourseSectionResponse::getId).containsExactly("c", "b", "a");
    assertThat(course.getSections()).extracting(BrokerCourseSectionResponse::getSortOrder).containsExactly(1, 2, 3);
    ArgumentCaptor<List<BrokerCourseSection>> saved = ArgumentCaptor.forClass(List.class);
    verify(repository).saveAll(saved.capture());
    assertThat(saved.getValue()).extracting(BrokerCourseSection::getId).containsExactlyInAnyOrder("a", "c");
    assertThat(saved.getValue()).allMatch(s -> NOW.equals(s.getUpdatedAt()) && ADMIN.equals(s.getUpdatedByAdminId()));
    AuditEntry audit = theAuditEntry();
    assertThat(audit.getAction()).isEqualTo("BROKER_COURSE_SECTION_REORDERED");
    assertThat(audit.getBefore()).isEqualTo(Map.of("sectionIds", List.of("a", "b", "c")));
    assertThat(audit.getAfter()).isEqualTo(Map.of("sectionIds", List.of("c", "b", "a")));
  }

  @Test
  void anOrderThatIsNotExactlyTheExistingSectionsIsRefused() {
    threeSections();
    List<List<String>> bad = new ArrayList<>();
    bad.add(List.of("a", "b"));
    bad.add(List.of("a", "b", "c", "d"));
    bad.add(List.of("a", "b", "x"));
    bad.add(List.of("a", "a", "b"));
    bad.add(null);

    for (List<String> ids : bad) {
      assertThatThrownBy(() -> service.reorder(new ReorderBrokerCourseRequest(ids), ADMIN))
          .isInstanceOf(ValidationException.class);
    }
    assertThatThrownBy(() -> service.reorder(null, ADMIN)).isInstanceOf(ValidationException.class);
    verify(repository, never()).saveAll(any());
    verifyNoInteractions(auditService);
  }
}
