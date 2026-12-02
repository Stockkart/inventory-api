package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import lombok.Data;

/** {@code POST /hr/worker/attendance-requests}. */
@Data
public class CreateAttendanceRequestRequest {
  /** yyyy-MM-dd: today or up to 7 days back (Asia/Kolkata). */
  private String date;
  /** HH:mm; null = not asked. At least one of the two. */
  private String checkIn;
  private String checkOut;
  private AttendanceRequestReason reason;
  /** Required for OTHER; at most 200 characters. */
  private String note;
}
