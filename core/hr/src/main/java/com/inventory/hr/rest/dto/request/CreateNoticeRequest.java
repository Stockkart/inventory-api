package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.NoticeAudience;
import java.util.List;
import lombok.Data;

/** {@code POST /hr/notices} (team-app-requests-notices R3.1). */
@Data
public class CreateNoticeRequest {
  /** Required, at most 80 characters. */
  private String title;
  /** Required, at most 1,000 characters. */
  private String body;
  private boolean important;
  /** Required. */
  private NoticeAudience audience;
  /** For CHOSEN: the employees, each ACTIVE and linked to a login. Ignored for EVERYONE. */
  private List<String> employeeIds;
}
