package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.PunchDirection;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** {@code POST /attendance/cards/punch}: the manager confirmed the person in front of them. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PunchStaffCardRequest {
  @ToString.Exclude private String card;
  /** The direction the manager saw and confirmed; refused when it is no longer the next one. */
  private PunchDirection direction;
  /** A UUID made by the phone per confirmation, so a resend is stored once. */
  private String punchId;
}
