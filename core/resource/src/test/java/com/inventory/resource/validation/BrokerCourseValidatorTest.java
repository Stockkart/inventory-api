package com.inventory.resource.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.resource.rest.dto.request.CreateBrokerCourseUploadUrlRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.LessonRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuestionRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.QuizRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest.SourceRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class BrokerCourseValidatorTest {

  private static final String BASE = "https://media.stockkart.co.in/course/";

  private final BrokerCourseValidator validator = new BrokerCourseValidator(BASE);

  private static LessonRequest lesson() {
    return LessonRequest.builder().title("Selling a plan").description("Three minutes").durationSec(180)
        .media(MediaRequest.builder()
            .sources(new ArrayList<>(List.of(
                SourceRequest.builder().url(BASE + "uploads/abc/intro_720.mp4").height(720).build())))
            .posterUrl(BASE + "uploads/abc/intro.jpg")
            .build())
        .build();
  }

  private static QuestionRequest question() {
    return QuestionRequest.builder().text("Who pays?").options(new ArrayList<>(List.of("Shop", "Broker")))
        .correctIndex(1).build();
  }

  private static UpsertBrokerCourseSectionRequest section() {
    return UpsertBrokerCourseSectionRequest.builder().title("Getting started").description("Basics")
        .active(true).lessons(new ArrayList<>(List.of(lesson())))
        .quiz(QuizRequest.builder().questions(new ArrayList<>(List.of(question()))).build()).build();
  }

  private void refused(UpsertBrokerCourseSectionRequest request, String message) {
    assertThatThrownBy(() -> validator.validateSection(request, true))
        .isInstanceOf(ValidationException.class)
        .satisfies(e -> assertThat(((ValidationException) e).getValidationErrors())
            .anyMatch(error -> error.contains(message)));
  }

  @Test
  void aCompleteSectionPasses() {
    assertThatCode(() -> validator.validateSection(section(), true)).doesNotThrowAnyException();
  }

  @Test
  void aNewSectionNeedsOnlyATitle() {
    UpsertBrokerCourseSectionRequest request = UpsertBrokerCourseSectionRequest.builder().title("Later").build();

    assertThatCode(() -> validator.validateSection(request, false)).doesNotThrowAnyException();
  }

  @Test
  void aFullReplaceMustSayActiveAndLessons() {
    UpsertBrokerCourseSectionRequest request = UpsertBrokerCourseSectionRequest.builder().title("Later").build();

    refused(request, "active is required");
    refused(request, "lessons is required");
  }

  @Test
  void aMissingBodyIsRefused() {
    assertThatThrownBy(() -> validator.validateSection(null, false)).isInstanceOf(ValidationException.class);
  }

  @Test
  void theTitleIsRequiredAndAtMost120Characters() {
    UpsertBrokerCourseSectionRequest request = section();
    request.setTitle("  ");
    refused(request, "title is required");
    request.setTitle("x".repeat(121));
    refused(request, "title must be at most 120");
    request.setTitle("x".repeat(120));
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void theDescriptionIsAtMost2000Characters() {
    UpsertBrokerCourseSectionRequest request = section();
    request.setDescription("x".repeat(2001));
    refused(request, "description must be at most 2000");
    request.setDescription("x".repeat(2000));
    request.getLessons().get(0).setDescription("x".repeat(2001));
    refused(request, "lessons[0].description must be at most 2000");
  }

  @Test
  void aSectionHoldsAtMost50Lessons() {
    UpsertBrokerCourseSectionRequest request = section();
    request.setLessons(new ArrayList<>(Collections.nCopies(51, lesson())));
    refused(request, "at most 50 lessons");
    request.setLessons(new ArrayList<>(Collections.nCopies(50, lesson())));
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void aLessonNeedsATitleOfAtMost120Characters() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getLessons().get(0).setTitle(null);
    refused(request, "lessons[0].title is required");
    request.getLessons().get(0).setTitle("x".repeat(121));
    refused(request, "lessons[0].title must be at most 120");
  }

  @Test
  void aLessonMayBeSavedWithoutMediaAsADraft() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getLessons().get(0).setMedia(null);
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();

    request.getLessons().get(0).setMedia(MediaRequest.builder().sources(List.of()).posterUrl(" ").build());
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void mediaMustSitUnderTheCourseBaseUrl() {
    for (String url : List.of(
        "https://evil.example.com/course/a.mp4",
        "https://media.stockkart.co.in/help/a.mp4",
        "http://media.stockkart.co.in/course/a.mp4",
        "https://media.stockkart.co.in/course/",
        BASE + "A.mp4",
        BASE + "a b.mp4",
        BASE + "a.mp4?x=1",
        BASE + "a.mp4#t=1",
        BASE + "../help/a.mp4",
        BASE + "a/../../b.mp4",
        BASE + "a//b.mp4",
        BASE + "/a.mp4",
        BASE + "%2e%2e/a.mp4",
        BASE + "x".repeat(300) + ".mp4")) {
      UpsertBrokerCourseSectionRequest request = section();
      request.getLessons().get(0).getMedia().getSources().get(0).setUrl(url);
      refused(request, "lessons[0].media.sources urls must be under " + BASE);

      UpsertBrokerCourseSectionRequest poster = section();
      poster.getLessons().get(0).getMedia().setPosterUrl(url);
      refused(poster, "lessons[0].media.posterUrl must be under " + BASE);
    }
    UpsertBrokerCourseSectionRequest missing = section();
    missing.getLessons().get(0).getMedia().getSources().get(0).setUrl(null);
    refused(missing, "lessons[0].media.sources urls must be under " + BASE);
  }

  @Test
  void aSourceNeedsASensibleHeight() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getLessons().get(0).getMedia().getSources().get(0).setHeight(null);
    refused(request, "height must be between 144 and 2160");
    request.getLessons().get(0).getMedia().getSources().get(0).setHeight(4320);
    refused(request, "height must be between 144 and 2160");
  }

  @Test
  void theDurationMustBePositive() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getLessons().get(0).setDurationSec(0);
    refused(request, "lessons[0].durationSec must be between");
    request.getLessons().get(0).setDurationSec(null);
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void aQuizMayBeLeftOutOrEmpty() {
    UpsertBrokerCourseSectionRequest request = section();
    request.setQuiz(null);
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
    request.setQuiz(QuizRequest.builder().questions(List.of()).build());
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void aQuizHoldsAtMost20Questions() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getQuiz().setQuestions(new ArrayList<>(Collections.nCopies(21, question())));
    refused(request, "at most 20 questions");
    request.getQuiz().setQuestions(new ArrayList<>(Collections.nCopies(20, question())));
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void aQuestionNeedsTextAndTwoToSixOptions() {
    UpsertBrokerCourseSectionRequest request = section();
    QuestionRequest question = request.getQuiz().getQuestions().get(0);
    question.setText(" ");
    refused(request, "quiz.questions[0].text is required");
    question.setText("Who pays?");
    question.setOptions(List.of("Only one"));
    question.setCorrectIndex(0);
    refused(request, "needs 2 to 6 options");
    question.setOptions(List.of("1", "2", "3", "4", "5", "6", "7"));
    refused(request, "needs 2 to 6 options");
    question.setOptions(null);
    refused(request, "needs 2 to 6 options");
    question.setOptions(List.of("1", "2", "3", "4", "5", "6"));
    question.setCorrectIndex(5);
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void anOptionIsOneTo300Characters() {
    UpsertBrokerCourseSectionRequest request = section();
    QuestionRequest question = request.getQuiz().getQuestions().get(0);
    question.setOptions(Arrays.asList("Shop", " "));
    refused(request, "options must be 1 to 300 characters");
    question.setOptions(Arrays.asList("Shop", null));
    refused(request, "options must be 1 to 300 characters");
    question.setOptions(List.of("Shop", "x".repeat(301)));
    refused(request, "options must be 1 to 300 characters");
    question.setOptions(List.of("Shop", "x".repeat(300)));
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void theRightAnswerMustBeOneOfTheOptions() {
    UpsertBrokerCourseSectionRequest request = section();
    QuestionRequest question = request.getQuiz().getQuestions().get(0);
    for (Integer bad : Arrays.asList(null, -1, 2)) {
      question.setCorrectIndex(bad);
      refused(request, "quiz.questions[0].correctIndex must point at one of the options");
    }
    question.setCorrectIndex(0);
    assertThatCode(() -> validator.validateSection(request, true)).doesNotThrowAnyException();
  }

  @Test
  void idsSentByTheClientMustBePlainAndNotRepeat() {
    UpsertBrokerCourseSectionRequest request = section();
    request.getLessons().get(0).setId("a.b");
    refused(request, "lessons[0].id must be");
    request.getLessons().get(0).setId("$set");
    refused(request, "lessons[0].id must be");
    request.getLessons().get(0).setId("0f8fad5bd9cb469fa16570867728950e");
    LessonRequest twin = lesson();
    twin.setId("0f8fad5bd9cb469fa16570867728950e");
    request.getLessons().add(twin);
    refused(request, "lessons[1].id repeats");

    UpsertBrokerCourseSectionRequest quiz = section();
    quiz.getQuiz().getQuestions().get(0).setId("q 1");
    refused(quiz, "quiz.questions[0].id must be");
    quiz.getQuiz().getQuestions().get(0).setId("665f1c2ab7e4a91d3c0e7f21");
    assertThatCode(() -> validator.validateSection(quiz, true)).doesNotThrowAnyException();
  }

  @Test
  void everyProblemIsReportedAtOnce() {
    UpsertBrokerCourseSectionRequest request = section();
    request.setTitle(null);
    request.getQuiz().getQuestions().get(0).setCorrectIndex(9);

    assertThatThrownBy(() -> validator.validateSection(request, true))
        .isInstanceOf(ValidationException.class)
        .satisfies(e -> assertThat(((ValidationException) e).getValidationErrors()).hasSize(2));
  }

  @Test
  void aNewOrderMustNameEveryExistingSectionOnce() {
    List<String> existing = List.of("a", "b", "c");

    assertThatCode(() -> validator.validateOrder(List.of("c", "a", "b"), existing)).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateOrder(List.of(), List.of())).doesNotThrowAnyException();
    for (List<String> bad : Arrays.asList(
        null,
        List.of("a", "b"),
        List.of("a", "b", "c", "d"),
        List.of("a", "b", "x"),
        List.of("a", "a", "b"),
        List.of("a", "b", "c", "c"),
        Arrays.asList("a", "b", null),
        List.<String>of())) {
      assertThatThrownBy(() -> validator.validateOrder(bad, existing)).isInstanceOf(ValidationException.class);
    }
  }

  @Test
  void anUploadNeedsAFileNameAndAnAllowedContentType() {
    for (String type : List.of("video/mp4", "image/jpeg", "image/png", "image/webp")) {
      assertThatCode(() -> validator.validateUpload(new CreateBrokerCourseUploadUrlRequest("a.bin", type)))
          .doesNotThrowAnyException();
    }
    for (String type : Arrays.asList(null, "", "video/webm", "text/html", "image/svg+xml", "VIDEO/MP4",
        "video/mp4; charset=utf-8")) {
      assertThatThrownBy(() -> validator.validateUpload(new CreateBrokerCourseUploadUrlRequest("a.mp4", type)))
          .isInstanceOf(ValidationException.class).hasMessageContaining("contentType");
    }
    assertThatThrownBy(() -> validator.validateUpload(new CreateBrokerCourseUploadUrlRequest(" ", "video/mp4")))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateUpload(
        new CreateBrokerCourseUploadUrlRequest("x".repeat(256), "video/mp4")))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateUpload(null)).isInstanceOf(ValidationException.class);
  }

  @Test
  void theBaseUrlMustBeHttpsExceptOnThisMachine() {
    for (String ok : List.of(BASE, "http://localhost:9000/course/", "http://127.0.0.1:9000/media/course/",
        "http://localhost/course/", " https://cdn.example.com/c/ ")) {
      assertThatCode(() -> new BrokerCourseValidator(ok)).doesNotThrowAnyException();
    }
    for (String bad : List.of("http://media.stockkart.co.in/course/", "https://media.stockkart.co.in/course",
        "http://localhost.evil.com/course/", "http://127.0.0.1.evil.com/course/", "ftp://localhost/course/",
        "https://media.stockkart.co.in/course/?x=1", "media.stockkart.co.in/course/", "https:///course/")) {
      assertThatThrownBy(() -> new BrokerCourseValidator(bad)).isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void anUnsetBaseUrlFallsBackToTheDefault() {
    assertThat(new BrokerCourseValidator("").mediaBaseUrl()).isEqualTo(BASE);
    assertThat(new BrokerCourseValidator(null).mediaBaseUrl()).isEqualTo(BASE);
  }

  @Test
  void aLocalBaseUrlAcceptsItsOwnMedia() {
    BrokerCourseValidator local = new BrokerCourseValidator("http://localhost:9000/media/course/");

    assertThat(local.isCourseMedia("http://localhost:9000/media/course/uploads/a/b.mp4")).isTrue();
    assertThat(local.isCourseMedia(BASE + "uploads/a/b.mp4")).isFalse();
  }
}
