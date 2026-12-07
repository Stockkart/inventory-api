package com.inventory.plan.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One page of the admin transaction audit, with the totals of the whole filtered set. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditTransactionsPageResponse {
  private List<AuditTransactionRow> entries;
  private int page;
  private int size;
  private long totalItems;
  private int totalPages;
  private AuditTransactionTotals totals;
}
