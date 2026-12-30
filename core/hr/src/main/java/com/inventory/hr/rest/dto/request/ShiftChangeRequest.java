package com.inventory.hr.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Give a shift, or the shop's hours, to employees from a date on (employee-shifts S2.2). The same
 * request with one id is the employee page's "Change shift".
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ShiftChangeRequest {
  /** 1–200 employee ids of the request's shop. */
  private List<String> employeeIds;
  /** A shift of the shop; null = the shop's hours. */
  private String shiftId;
  /** yyyy-MM-dd, not in a closed or finalised pay period. */
  private String from;
}
