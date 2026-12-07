package com.inventory.plan.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One page of the admin shop audit list, with the summary of the whole scope. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditShopsPageResponse {
  private List<AuditShopRow> entries;
  private int page;
  private int size;
  private long totalItems;
  private int totalPages;
  private AuditShopsSummary summary;
}
