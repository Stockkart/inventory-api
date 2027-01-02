package com.inventory.resource.rest.dto.request;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A broker's answers to one section's quiz: question id → position of the chosen option. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubmitBrokerCourseQuizRequest {
  private Map<String, Integer> answers;
}
