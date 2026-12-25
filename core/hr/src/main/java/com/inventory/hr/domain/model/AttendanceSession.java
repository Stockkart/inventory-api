package com.inventory.hr.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One check-in → check-out stretch of a day (team-app-fixes R13.2), both {@code HH:mm} wall time
 * in Asia/Kolkata like {@link AttendanceDay#getInTime()}. {@code out} null = still checked in, or
 * the check-out was never made; such a session adds no worked minutes.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AttendanceSession {
  /** HH:mm. */
  private String in;
  /** HH:mm; null = open. */
  private String out;
}
