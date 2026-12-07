package com.inventory.plan.service.audit;

import com.inventory.plan.utils.constants.CampaignConstants;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Filters and paging of the audit transaction list; built by {@code AuditQueryValidator}. {@code from}
 * and {@code to} are inclusive IST days, both null only when {@code shopId} is set without a range (the
 * shop's whole history). {@code status} is a stored order status. {@code page} is zero-based. Null
 * filters mean "any".
 */
public record TransactionAuditQuery(TransactionDateBy dateBy, LocalDate from, LocalDate to, String status,
    Boolean refunded, String shopId, AuditKind kind, String query, int page, int size) {

  /** False for a shop's whole history. */
  public boolean windowed() {
    return from != null;
  }

  /** Start of {@code from} in IST; null without a window. */
  public Instant rangeStart() {
    return windowed() ? from.atStartOfDay(CampaignConstants.CAMPAIGN_ZONE).toInstant() : null;
  }

  /** Start of the day after {@code to} in IST (exclusive); null without a window. */
  public Instant rangeEnd() {
    return windowed() ? to.plusDays(1).atStartOfDay(CampaignConstants.CAMPAIGN_ZONE).toInstant() : null;
  }

  /** True when there is no window (whole history, null dates included) or {@code at} falls inside it. */
  public boolean inRange(Instant at) {
    if (!windowed()) {
      return true;
    }
    return at != null && !at.isBefore(rangeStart()) && at.isBefore(rangeEnd());
  }
}
