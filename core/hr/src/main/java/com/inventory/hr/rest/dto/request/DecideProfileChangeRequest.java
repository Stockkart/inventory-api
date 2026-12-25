package com.inventory.hr.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Body of approve / reject on a profile change request; the note is optional. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DecideProfileChangeRequest {
  private String note;
}
