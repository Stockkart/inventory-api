package com.inventory.resource.utils;

import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.domain.model.BrokerCourseSection.Lesson;
import java.util.List;

/**
 * What a broker may see of the course: a lesson needs a video, and a section must be active and
 * have at least one such lesson. Drafts and inactive sections exist for admins only.
 */
public final class BrokerCourseVisibility {

  private BrokerCourseVisibility() {}

  public static boolean isVisible(Lesson lesson) {
    return lesson != null
        && lesson.getId() != null
        && lesson.getMedia() != null
        && lesson.getMedia().getSources() != null
        && lesson.getMedia().getSources().stream().anyMatch(s -> s != null && s.getUrl() != null);
  }

  public static List<Lesson> visibleLessons(BrokerCourseSection section) {
    if (section == null || section.getLessons() == null) {
      return List.of();
    }
    return section.getLessons().stream().filter(BrokerCourseVisibility::isVisible).toList();
  }

  public static boolean isVisible(BrokerCourseSection section) {
    return section != null && section.isActive() && !visibleLessons(section).isEmpty();
  }

  /** The sections a broker sees, in the order given. */
  public static List<BrokerCourseSection> visibleSections(List<BrokerCourseSection> sections) {
    return sections == null
        ? List.of()
        : sections.stream().filter(BrokerCourseVisibility::isVisible).toList();
  }

  public static boolean hasQuiz(BrokerCourseSection section) {
    return section != null
        && section.getQuiz() != null
        && section.getQuiz().getQuestions() != null
        && !section.getQuiz().getQuestions().isEmpty();
  }
}
