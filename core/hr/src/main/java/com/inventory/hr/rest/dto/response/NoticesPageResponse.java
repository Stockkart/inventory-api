package com.inventory.hr.rest.dto.response;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code GET /hr/notices}: one page, newest first. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NoticesPageResponse {
  private List<NoticeResponse> items = new ArrayList<>();
  private int page;
  private int size;
  private long totalItems;
}
