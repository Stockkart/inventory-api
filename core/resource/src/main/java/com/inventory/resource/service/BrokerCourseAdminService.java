package com.inventory.resource.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.model.BrokerCourseSection.Lesson;
import com.inventory.resource.domain.model.BrokerCourseSection.Media;
import com.inventory.resource.domain.model.BrokerCourseSection.Question;
import com.inventory.resource.domain.model.BrokerCourseSection.Quiz;
import com.inventory.resource.domain.model.BrokerCourseSection.Source;
import com.inventory.resource.domain.repository.BrokerCourseSectionRepository;
import com.inventory.resource.mapper.BrokerCourseMapper;
import com.inventory.resource.rest.dto.request.ReorderBrokerCourseRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.LessonRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuestionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuizRequest;
import com.inventory.resource.rest.dto.response.AdminBrokerCourseResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseSectionResponse;
import com.inventory.resource.validation.BrokerCourseValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Platform-admin management of the broker course ({@code /api/v1/admin/broker-course}). */
@Slf4j
@Service
public class BrokerCourseAdminService {

  static final String CREATED = "BROKER_COURSE_SECTION_CREATED";
  static final String UPDATED = "BROKER_COURSE_SECTION_UPDATED";
  static final String DELETED = "BROKER_COURSE_SECTION_DELETED";
  static final String REORDERED = "BROKER_COURSE_SECTION_REORDERED";
  static final String TARGET_SECTION = "BROKER_COURSE_SECTION";
  static final String TARGET_COURSE = "BROKER_COURSE";

  private final BrokerCourseSectionRepository repository;
  private final BrokerCourseMapper mapper;
  private final BrokerCourseValidator validator;
  private final AuditService auditService;
  private final Clock clock;

  @Autowired
  public BrokerCourseAdminService(
      BrokerCourseSectionRepository repository,
      BrokerCourseMapper mapper,
      BrokerCourseValidator validator,
      AuditService auditService) {
    this(repository, mapper, validator, auditService, Clock.systemUTC());
  }

  BrokerCourseAdminService(
      BrokerCourseSectionRepository repository,
      BrokerCourseMapper mapper,
      BrokerCourseValidator validator,
      AuditService auditService,
      Clock clock) {
    this.repository = repository;
    this.mapper = mapper;
    this.validator = validator;
    this.auditService = auditService;
    this.clock = clock;
  }

  /** Every section in the order shown, inactive ones, drafts and right answers included. */
  public AdminBrokerCourseResponse course() {
    return AdminBrokerCourseResponse.builder()
        .sections(mapper.toAdminResponseList(repository.findAllByOrderBySortOrderAscIdAsc()))
        .build();
  }

  /** Adds a section after the last one. Active unless the request says otherwise. */
  public BrokerCourseSectionResponse create(UpsertBrokerCourseSectionRequest request, String adminId) {
    validator.validateSection(request, false);
    Instant now = clock.instant();
    int last = repository.findAll().stream().mapToInt(BrokerCourseSection::getSortOrder).max().orElse(0);
    BrokerCourseSection section = new BrokerCourseSection();
    section.setSortOrder(last + 1);
    section.setCreatedAt(now);
    apply(section, request, request.getActive() == null || request.getActive(), adminId, now);

    BrokerCourseSection saved = repository.save(section);
    audit(CREATED, TARGET_SECTION, saved.getId(), adminId, null, summary(saved));
    log.info("[broker-course] section {} created by admin {}", saved.getId(), adminId);
    return mapper.toAdminResponse(saved);
  }

  /**
   * Replaces everything but the id, the position and {@code createdAt}. Lessons and questions that
   * come with an id keep it; the others get a new one.
   */
  public BrokerCourseSectionResponse update(
      String sectionId, UpsertBrokerCourseSectionRequest request, String adminId) {
    BrokerCourseSection section = find(sectionId);
    validator.validateSection(request, true);
    Map<String, Object> before = summary(section);
    Instant now = clock.instant();
    apply(section, request, request.getActive(), adminId, now);

    BrokerCourseSection saved = repository.save(section);
    audit(UPDATED, TARGET_SECTION, saved.getId(), adminId, before, summary(saved));
    log.info("[broker-course] section {} saved by admin {} (active={})", saved.getId(), adminId, saved.isActive());
    return mapper.toAdminResponse(saved);
  }

  /** Brokers' ticks and scores for the section stay stored; they are no longer shown. */
  public void delete(String sectionId, String adminId) {
    BrokerCourseSection section = find(sectionId);
    repository.delete(section);
    audit(DELETED, TARGET_SECTION, section.getId(), adminId, summary(section), null);
    log.info("[broker-course] section {} deleted by admin {}", section.getId(), adminId);
  }

  /** Rewrites every section's position: the first id gets 1. */
  public AdminBrokerCourseResponse reorder(ReorderBrokerCourseRequest request, String adminId) {
    List<BrokerCourseSection> sections = new ArrayList<>(repository.findAllByOrderBySortOrderAscIdAsc());
    List<String> oldOrder = sections.stream().map(BrokerCourseSection::getId).toList();
    List<String> newOrder = request == null ? null : request.getSectionIds();
    validator.validateOrder(newOrder, oldOrder);

    Instant now = clock.instant();
    List<BrokerCourseSection> moved = new ArrayList<>();
    for (BrokerCourseSection section : sections) {
      int position = newOrder.indexOf(section.getId()) + 1;
      if (section.getSortOrder() != position) {
        section.setSortOrder(position);
        section.setUpdatedAt(now);
        section.setUpdatedByAdminId(adminId);
        moved.add(section);
      }
    }
    if (!moved.isEmpty()) {
      repository.saveAll(moved);
    }
    audit(REORDERED, TARGET_COURSE, null, adminId,
        Map.of("sectionIds", oldOrder), Map.of("sectionIds", List.copyOf(newOrder)));
    sections.sort(Comparator.comparingInt(BrokerCourseSection::getSortOrder));
    return AdminBrokerCourseResponse.builder().sections(mapper.toAdminResponseList(sections)).build();
  }

  private BrokerCourseSection find(String sectionId) {
    return repository.findById(sectionId)
        .orElseThrow(() -> new ResourceNotFoundException("Course section", "id", sectionId));
  }

  private void apply(
      BrokerCourseSection section, UpsertBrokerCourseSectionRequest request, boolean active,
      String adminId, Instant now) {
    section.setTitle(request.getTitle().trim());
    section.setDescription(blankToNull(request.getDescription()));
    section.setActive(active);
    section.setLessons(toLessons(request.getLessons()));
    section.setQuiz(toQuiz(request.getQuiz()));
    if (section.getCreatedAt() == null) {
      section.setCreatedAt(now);
    }
    section.setUpdatedAt(now);
    section.setUpdatedByAdminId(adminId);
  }

  private static List<Lesson> toLessons(List<LessonRequest> lessons) {
    List<Lesson> out = new ArrayList<>();
    if (lessons == null) {
      return out;
    }
    for (LessonRequest lesson : lessons) {
      out.add(Lesson.builder()
          .id(idOrNew(lesson.getId()))
          .title(lesson.getTitle().trim())
          .description(blankToNull(lesson.getDescription()))
          .durationSec(lesson.getDurationSec())
          .media(toMedia(lesson.getMedia()))
          .build());
    }
    return out;
  }

  /** Null when nothing was uploaded yet: the lesson is a draft. */
  private static Media toMedia(MediaRequest media) {
    if (media == null) {
      return null;
    }
    List<Source> sources = media.getSources() == null ? List.of() : media.getSources().stream()
        .map(s -> Source.builder().url(s.getUrl()).height(s.getHeight()).build())
        .sorted(Comparator.comparing(Source::getHeight).reversed())
        .toList();
    String poster = blankToNull(media.getPosterUrl());
    if (sources.isEmpty() && poster == null) {
      return null;
    }
    return Media.builder().sources(new ArrayList<>(sources)).posterUrl(poster).build();
  }

  private static Quiz toQuiz(QuizRequest quiz) {
    List<Question> out = new ArrayList<>();
    if (quiz != null && quiz.getQuestions() != null) {
      for (QuestionRequest question : quiz.getQuestions()) {
        out.add(Question.builder()
            .id(idOrNew(question.getId()))
            .text(question.getText().trim())
            .options(new ArrayList<>(question.getOptions().stream().map(String::trim).toList()))
            .correctIndex(question.getCorrectIndex())
            .build());
      }
    }
    return Quiz.builder().questions(out).build();
  }

  private static String idOrNew(String id) {
    return id == null || id.isBlank() ? UUID.randomUUID().toString().replace("-", "") : id;
  }

  private void audit(
      String action, String targetType, String targetId, String adminId,
      Map<String, Object> before, Map<String, Object> after) {
    auditService.record(AuditEntry.builder()
        .actorUserId(adminId)
        .actorType(AuditUserType.ADMIN)
        .action(action)
        .targetType(targetType)
        .targetId(targetId)
        .before(before)
        .after(after)
        .source(AuditSource.ADMIN_UI)
        .build());
  }

  /** What the audit trail keeps of a section: enough to see what changed, not the whole content. */
  private static Map<String, Object> summary(BrokerCourseSection section) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("title", section.getTitle());
    out.put("active", section.isActive());
    out.put("sortOrder", section.getSortOrder());
    out.put("lessonIds", section.getLessons() == null
        ? List.of() : section.getLessons().stream().map(Lesson::getId).toList());
    out.put("questionIds", section.getQuiz() == null || section.getQuiz().getQuestions() == null
        ? List.of() : section.getQuiz().getQuestions().stream().map(Question::getId).toList());
    return out;
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }
}
