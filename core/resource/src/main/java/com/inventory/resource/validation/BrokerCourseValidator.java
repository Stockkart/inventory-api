package com.inventory.resource.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.resource.rest.dto.request.CreateBrokerCourseUploadUrlRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.LessonRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuestionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.SourceRequest;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Checks an admin's broker-course saves. Lesson media must sit under the configured course media
 * base URL (our own public bucket), so a saved lesson can never point the player at another site.
 */
@Component
public class BrokerCourseValidator {

  public static final String DEFAULT_MEDIA_BASE_URL = "https://media.stockkart.co.in/course/";

  /** File types an admin may upload, with the file endings each may carry (the first is the default). */
  public static final Map<String, List<String>> UPLOAD_CONTENT_TYPES = Map.of(
      "video/mp4", List.of("mp4"),
      "image/jpeg", List.of("jpg", "jpeg"),
      "image/png", List.of("png"),
      "image/webp", List.of("webp"));

  /**
   * Lesson and question ids: a UUID without dashes or an ObjectId string, as the server makes them.
   * They become field names in a broker's progress document, so no '.' or '$'.
   */
  private static final Pattern ITEM_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

  private static final Pattern BASE_URL =
      Pattern.compile("^(https://[^/?#\\s]+|http://(localhost|127\\.0\\.0\\.1)(:\\d{1,5})?)/[^?#\\s]*$");

  static final int MAX_TITLE = 120;
  static final int MAX_DESCRIPTION = 2000;
  static final int MAX_LESSONS = 50;
  static final int MAX_QUESTIONS = 20;
  static final int MAX_QUESTION_TEXT = 1000;
  static final int MIN_OPTIONS = 2;
  static final int MAX_OPTIONS = 6;
  static final int MAX_OPTION_TEXT = 300;
  static final int MAX_URL = 300;
  static final int MAX_SOURCES = 4;
  static final int MAX_DURATION_SEC = 6 * 60 * 60;
  static final int MAX_FILE_NAME = 255;

  private final String mediaBaseUrl;

  public BrokerCourseValidator(
      @Value("${course.media.base-url:" + DEFAULT_MEDIA_BASE_URL + "}") String mediaBaseUrl) {
    // An empty COURSE_MEDIA_BASE_URL= line in .env means "not chosen": the default.
    String base = mediaBaseUrl == null || mediaBaseUrl.isBlank() ? DEFAULT_MEDIA_BASE_URL : mediaBaseUrl.trim();
    if (!BASE_URL.matcher(base).matches() || !base.endsWith("/")) {
      throw new IllegalStateException(
          "course.media.base-url (COURSE_MEDIA_BASE_URL) must be an https URL ending in '/'"
              + " (http is accepted only for localhost or 127.0.0.1), got: " + mediaBaseUrl);
    }
    this.mediaBaseUrl = base;
  }

  public String mediaBaseUrl() {
    return mediaBaseUrl;
  }

  /**
   * @param fullReplace true for PUT: {@code active} and {@code lessons} must be present, so a
   *     save that forgot them cannot switch a section on or drop its lessons
   */
  public void validateSection(UpsertBrokerCourseSectionRequest request, boolean fullReplace) {
    if (request == null) {
      throw new ValidationException("Request body is required");
    }
    Set<String> errors = new LinkedHashSet<>();
    checkTitle("title", request.getTitle(), errors);
    checkDescription("description", request.getDescription(), errors);
    if (fullReplace && request.getActive() == null) {
      errors.add("active is required (true or false)");
    }
    if (fullReplace && request.getLessons() == null) {
      errors.add("lessons is required (an empty list removes every lesson)");
    }
    checkLessons(request.getLessons(), errors);
    checkQuestions(request.getQuiz() == null ? null : request.getQuiz().getQuestions(), errors);
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  /** The new order must name every existing section exactly once. */
  public void validateOrder(List<String> sectionIds, Collection<String> existingIds) {
    if (sectionIds == null) {
      throw new ValidationException("sectionIds is required");
    }
    Set<String> requested = new HashSet<>(sectionIds);
    if (requested.contains(null) || requested.size() != sectionIds.size()) {
      throw new ValidationException("sectionIds must not repeat or be empty values");
    }
    if (!requested.equals(new HashSet<>(existingIds))) {
      throw new ValidationException(
          "sectionIds must be exactly the ids of the existing sections; reload the course and try again");
    }
  }

  public void validateUpload(CreateBrokerCourseUploadUrlRequest request) {
    if (request == null) {
      throw new ValidationException("Request body is required");
    }
    Set<String> errors = new LinkedHashSet<>();
    if (isBlank(request.getFileName())) {
      errors.add("fileName is required");
    } else if (request.getFileName().length() > MAX_FILE_NAME) {
      errors.add("fileName must be at most " + MAX_FILE_NAME + " characters");
    }
    if (request.getContentType() == null || !UPLOAD_CONTENT_TYPES.containsKey(request.getContentType())) {
      errors.add("contentType must be video/mp4, image/jpeg, image/png or image/webp");
    }
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  /** Under our base URL, no traversal, query or fragment, plain path characters only. */
  public boolean isCourseMedia(String url) {
    if (url == null || url.length() > MAX_URL || !url.startsWith(mediaBaseUrl)) {
      return false;
    }
    String rest = url.substring(mediaBaseUrl.length());
    return rest.matches("[a-z0-9][a-z0-9/_.-]*") && !rest.contains("..") && !rest.contains("//");
  }

  private void checkLessons(List<LessonRequest> lessons, Set<String> errors) {
    if (lessons == null) {
      return;
    }
    if (lessons.size() > MAX_LESSONS) {
      errors.add("a section holds at most " + MAX_LESSONS + " lessons");
      return;
    }
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < lessons.size(); i++) {
      String at = "lessons[" + i + "]";
      LessonRequest lesson = lessons.get(i);
      if (lesson == null) {
        errors.add(at + " is empty");
        continue;
      }
      checkId(at, lesson.getId(), ids, errors);
      checkTitle(at + ".title", lesson.getTitle(), errors);
      checkDescription(at + ".description", lesson.getDescription(), errors);
      if (lesson.getDurationSec() != null
          && (lesson.getDurationSec() < 1 || lesson.getDurationSec() > MAX_DURATION_SEC)) {
        errors.add(at + ".durationSec must be between 1 and " + MAX_DURATION_SEC);
      }
      if (lesson.getMedia() != null) {
        checkMedia(at + ".media", lesson.getMedia(), errors);
      }
    }
  }

  private void checkMedia(String at, MediaRequest media, Set<String> errors) {
    List<SourceRequest> sources = media.getSources();
    if (sources != null && sources.size() > MAX_SOURCES) {
      errors.add(at + ".sources allows at most " + MAX_SOURCES + " files");
    } else if (sources != null) {
      for (SourceRequest source : sources) {
        if (source == null || !isCourseMedia(source.getUrl())) {
          errors.add(at + ".sources urls must be under " + mediaBaseUrl
              + " and use only lowercase letters, digits and / _ . -");
        }
        if (source != null
            && (source.getHeight() == null || source.getHeight() < 144 || source.getHeight() > 2160)) {
          errors.add(at + ".sources height must be between 144 and 2160");
        }
      }
    }
    if (!isBlank(media.getPosterUrl()) && !isCourseMedia(media.getPosterUrl())) {
      errors.add(at + ".posterUrl must be under " + mediaBaseUrl
          + " and use only lowercase letters, digits and / _ . -");
    }
  }

  private void checkQuestions(List<QuestionRequest> questions, Set<String> errors) {
    if (questions == null) {
      return;
    }
    if (questions.size() > MAX_QUESTIONS) {
      errors.add("a quiz holds at most " + MAX_QUESTIONS + " questions");
      return;
    }
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < questions.size(); i++) {
      String at = "quiz.questions[" + i + "]";
      QuestionRequest question = questions.get(i);
      if (question == null) {
        errors.add(at + " is empty");
        continue;
      }
      checkId(at, question.getId(), ids, errors);
      if (isBlank(question.getText())) {
        errors.add(at + ".text is required");
      } else if (question.getText().trim().length() > MAX_QUESTION_TEXT) {
        errors.add(at + ".text must be at most " + MAX_QUESTION_TEXT + " characters");
      }
      List<String> options = question.getOptions();
      int optionCount = options == null ? 0 : options.size();
      if (optionCount < MIN_OPTIONS || optionCount > MAX_OPTIONS) {
        errors.add(at + " needs " + MIN_OPTIONS + " to " + MAX_OPTIONS + " options");
      } else {
        for (String option : options) {
          if (isBlank(option) || option.trim().length() > MAX_OPTION_TEXT) {
            errors.add(at + " options must be 1 to " + MAX_OPTION_TEXT + " characters");
            break;
          }
        }
      }
      if (question.getCorrectIndex() == null
          || question.getCorrectIndex() < 0
          || question.getCorrectIndex() >= optionCount) {
        errors.add(at + ".correctIndex must point at one of the options");
      }
    }
  }

  /** A missing id is fine (the server makes one); a given id must be well-formed and not repeat. */
  private static void checkId(String at, String id, Set<String> seen, Set<String> errors) {
    if (isBlank(id)) {
      return;
    }
    if (!ITEM_ID.matcher(id).matches()) {
      errors.add(at + ".id must be 1 to 64 letters, digits, '-' or '_' (leave it out for a new item)");
    } else if (!seen.add(id)) {
      errors.add(at + ".id repeats another item's id");
    }
  }

  private static void checkTitle(String field, String title, Set<String> errors) {
    if (isBlank(title)) {
      errors.add(field + " is required");
    } else if (title.trim().length() > MAX_TITLE) {
      errors.add(field + " must be at most " + MAX_TITLE + " characters");
    }
  }

  private static void checkDescription(String field, String description, Set<String> errors) {
    if (description != null && description.length() > MAX_DESCRIPTION) {
      errors.add(field + " must be at most " + MAX_DESCRIPTION + " characters");
    }
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
