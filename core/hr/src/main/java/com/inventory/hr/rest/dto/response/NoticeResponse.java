package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.enums.NoticeAudience;
import com.inventory.hr.domain.model.enums.NoticeStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A notice as the web shows it (SEND_NOTICES): what was sent, to how many, how many read it. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NoticeResponse {
  private String id;
  private String title;
  private String body;
  private boolean important;
  private NoticeAudience audience;
  private NoticeStatus status;
  private String sentByName;
  private Instant createdAt;
  private Instant withdrawnAt;
  private int recipientCount;
  private int readCount;
  /** Who it went to and whether each read it: on {@code GET /hr/notices/{id}} only, else null. */
  private List<NoticeRecipientResponse> recipients;
}
