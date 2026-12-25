package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.enums.HrNotificationType;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One inbox row for the caller; text has names and dates only. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HrNotificationResponse {
  private String id;
  private HrNotificationType type;
  private String leaveRequestId;
  /** The join or link request this is about (worker-app R4.13); null for other types. */
  private String joinRequestId;
  private String text;
  private Instant createdAt;
  private boolean read;
  /** The attendance request this is about; null for other types. */
  private String attendanceRequestId;
  /** The notice this is about (NOTICE rows); null for other types. */
  private String noticeId;
  /** The profile change request this is about (PROFILE_CHANGE_* rows); null for other types. */
  private String profileChangeRequestId;
}
