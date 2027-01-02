package com.inventory.resource.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The whole course for platform admins, sections in the order shown. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminBrokerCourseResponse {
  private List<BrokerCourseSectionResponse> sections;
}
