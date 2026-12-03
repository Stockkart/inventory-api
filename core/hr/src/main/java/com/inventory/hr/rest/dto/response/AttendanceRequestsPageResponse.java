package com.inventory.hr.rest.dto.response;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code GET /hr/attendance-requests}: one page, newest first, and the shop's waiting count. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AttendanceRequestsPageResponse {
  private List<AttendanceRequestResponse> items = new ArrayList<>();
  private int page;
  private int size;
  private long totalItems;
  /** PENDING requests of the shop, for the tab's badge. */
  private long pending;
}
