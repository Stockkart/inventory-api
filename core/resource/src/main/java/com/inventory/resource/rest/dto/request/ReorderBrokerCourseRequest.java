package com.inventory.resource.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The ids of every section, in the new order. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReorderBrokerCourseRequest {
  private List<String> sectionIds;
}
