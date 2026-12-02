package com.inventory.hr.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** How many holidays a bulk save added, and how many dates were already holidays. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BulkHolidaysResponse {
  private int added;
  private int skipped;
}
