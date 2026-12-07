package com.inventory.user.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One page of the admin Users audit list, with the summary of all users. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditUsersPageResponse {
  private List<AuditUserRow> entries;
  private int page;
  private int size;
  private long totalItems;
  private int totalPages;
  private AuditUsersSummary summary;
}
