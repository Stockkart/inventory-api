package com.inventory.resource.service;

import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.model.BrokerCourseSection.Lesson;
import com.inventory.resource.domain.model.BrokerCourseSection.Media;
import com.inventory.resource.domain.model.BrokerCourseSection.Question;
import com.inventory.resource.domain.model.BrokerCourseSection.Quiz;
import com.inventory.resource.domain.model.BrokerCourseSection.Source;
import java.util.ArrayList;
import java.util.List;

/** Course sections for the broker-course tests. */
final class BrokerCourseTestFixtures {

  static final String BASE = "https://media.stockkart.co.in/course/";

  private BrokerCourseTestFixtures() {}

  static Lesson lesson(String id) {
    return Lesson.builder().id(id).title("Lesson " + id).description("About " + id).durationSec(240)
        .media(Media.builder()
            .sources(new ArrayList<>(List.of(
                Source.builder().url(BASE + id + "-1080.mp4").height(1080).build(),
                Source.builder().url(BASE + id + "-720.mp4").height(720).build())))
            .posterUrl(BASE + id + ".jpg")
            .build())
        .build();
  }

  static Lesson draft(String id) {
    return Lesson.builder().id(id).title("Draft " + id).build();
  }

  static Question question(String id, int correctIndex) {
    return Question.builder().id(id).text("Question " + id)
        .options(new ArrayList<>(List.of("A", "B", "C"))).correctIndex(correctIndex).build();
  }

  static BrokerCourseSection section(String id, int sortOrder, boolean active, List<Lesson> lessons,
      List<Question> questions) {
    return BrokerCourseSection.builder().id(id).title("Section " + id).description("Why " + id)
        .sortOrder(sortOrder).active(active).lessons(new ArrayList<>(lessons))
        .quiz(Quiz.builder().questions(new ArrayList<>(questions)).build()).build();
  }
}
