package com.inventory.hr.rest.dto.request;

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
  /** Shown to the worker; at most 200 characters. */
  private String note;
}
