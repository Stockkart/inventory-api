package com.inventory.plan.service.audit;

import com.inventory.plan.domain.model.ShopCreditSource;
import com.inventory.plan.utils.constants.CampaignConstants;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Filters and paging of the audit wallet ledger; built by {@code AuditQueryValidator}. {@code from} and
 * {@code to} are inclusive IST days, both null only when {@code shopId} is set without a range (the
 * shop's whole history). {@code page} is zero-based. Null filters mean "any".
 */
public record WalletAuditQuery(LocalDate from, LocalDate to, String shopId, ShopCreditSource source,
    String query, int page, int size) {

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
}
