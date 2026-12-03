package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.NoticeAudience;
import com.inventory.hr.domain.model.enums.NoticeStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A notice the owner or a manager sends to the shop's staff (team-app-requests-notices R3). The
 * recipients are fixed when it is sent: for EVERYONE, the ACTIVE employees linked to a login at
 * that moment (the sender left out); someone linked later does not get an old notice. Each
 * recipient also gets a NOTICE row in {@code hr_notifications} (the Home banner).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_notices")
public class HrNotice {

  @Id private String id;
  private String shopId;
  /** At most 80 characters. */
  private String title;
  /** At most 1,000 characters. */
  private String body;
  /** Shown first and marked in the app; later keeps its push banner until read (D4). */
  private boolean important;
  private NoticeAudience audience;
  private List<Recipient> recipients = new ArrayList<>();
  /** The recipients' logins, for the app's list (index {@code shop_recipient_created}). */
  private List<String> recipientUserIds = new ArrayList<>();
  /** Recipients who opened it. */
  private List<String> readByUserIds = new ArrayList<>();
  private NoticeStatus status;
  private String sentByUserId;
  /** The sender's name when it was sent, for the app ("From Ravi Sharma"). */
  private String sentByName;
  private Instant createdAt;
  private Instant withdrawnAt;
  private String withdrawnByUserId;

  /** One employee the notice went to, and their login. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Recipient {
    private String employeeId;
    private String userId;
  }
}
