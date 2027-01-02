package com.inventory.resource.mapper;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import com.inventory.resource.domain.model.BrokerCourseSection;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseSectionResponse;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface BrokerCourseMapper {

  /** The whole section, right answers included: platform admins only. */
  BrokerCourseSectionResponse toAdminResponse(BrokerCourseSection section);

  List<BrokerCourseSectionResponse> toAdminResponseList(List<BrokerCourseSection> sections);

  /** {@code watched} is left false; the service sets it from the broker's progress. */
  BrokerCourseResponse.LessonResponse toBrokerLesson(BrokerCourseSection.Lesson lesson);

  /** The target has no field for the right answer. */
  BrokerCourseResponse.QuestionResponse toBrokerQuestion(BrokerCourseSection.Question question);

  BrokerCourseResponse.ResultResponse toResult(BrokerCourseProgress.QuizProgress progress);
}
