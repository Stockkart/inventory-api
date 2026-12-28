package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.AttendanceSession;
import java.util.List;
import lombok.Data;

/**
 * {@code POST /hr/attendance-requests/{id}/approve} and {@code /reject}. On approve the times
 * default to the asked ones; a manager may correct them. On reject only {@code note} is read.
 */
@Data
public class DecideAttendanceRequestRequest {
  /** HH:mm; null = the asked time (which may itself be null). */
  private String checkIn;
  private String checkOut;
  /**
   * Approve only: the sessions to write instead of the asked ones (same rules as on create); null
   * or empty = {@code checkIn}/{@code checkOut}, else the asked times or sessions.
   */
  private List<AttendanceSession> sessions;
  /** Shown to the worker; at most 200 characters. */
  private String note;
}
