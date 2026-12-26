package com.inventory.loyalty.rest.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;

/** Never carries the saved email. */
@Data
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class MemberResponse {
  private boolean enabled;
  private boolean member;
  private String name;
  /** Null when no email was sent to check. */
  private Boolean emailMatches;
}
