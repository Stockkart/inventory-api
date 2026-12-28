package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.NotificationAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** In-app HR inbox row (R6.9). Mongo removes rows 90 days after {@code createdAt} (TTL index). */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_notifications")
public class HrNotification {

  @Id private String id;
  private String shopId;
  private NotificationAudience audience;
  /** null = APPROVERS row. */
  private String recipientUserId;
  private HrNotificationType type;
  private String leaveRequestId;
  /** The {@code hr_join_requests} row this is about (worker-app R4.13); null for other types. */
  private String joinRequestId;
  /** The {@code hr_attendance_requests} row this is about; null for other types. */
  private String attendanceRequestId;
  /** The {@code hr_notices} row this is about; null for other types. */
  private String noticeId;
  /** The {@code hr_profile_change_requests} row this is about; null for other types. */
  private String profileChangeRequestId;
  /** Name and dates only; never pay data. */
  private String text;
  /** Who sent a {@code PAY_QUERY}; null for every other type (its daily limit counts these). */
  private String senderUserId;
  /** null = nobody read it. */
  private List<String> readByUserIds = new ArrayList<>();
  private Instant createdAt;
}
