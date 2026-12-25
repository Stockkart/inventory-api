package com.inventory.hr.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code POST /api/v1/hr/attendance/rederive?period=}: days of a salary month worked out again
 * from their punches (team-app-fixes R16.2).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RederiveAttendanceResponse {
  /** Salary month, YYYY-MM. */
  private String period;
  /** First and last date of the salary month, yyyy-MM-dd. */
  private String from;
  private String to;
  /** Days from punches that were written again (their hours or status may have changed). */
  private int updated;
  /** Days from punches that already matched today's rules. */
  private int unchanged;
  /** Days marked by hand that also have punches; never changed by this call. */
  private int handMarked;
  /** Days that changed while this ran (a hand mark or a new punch landed); left as they are. */
  private int skipped;
}
