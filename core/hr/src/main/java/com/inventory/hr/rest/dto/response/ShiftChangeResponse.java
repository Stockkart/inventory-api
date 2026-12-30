package com.inventory.hr.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What a shift change did (employee-shifts S2.2). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ShiftChangeResponse {
  /** Employees given the shift; each has one audit row. */
  private int changed;
  /** Exited employees left as they are. */
  private int skipped;
  /** Of the changed ones, how many had own hours, now cleared (D7). */
  private int ownHoursCleared;
}
