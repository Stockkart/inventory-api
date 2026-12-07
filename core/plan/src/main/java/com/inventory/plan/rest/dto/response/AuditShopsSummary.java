package com.inventory.plan.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Counts over every shop in scope (approved and active, or all with includeInactive), ignoring other filters. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditShopsSummary {
  private long total;
  private long trial;
  private long activePaid;
  private long expiringIn7Days;
  private long expiringIn30Days;
  private long trialEnded;
  private long planExpired;
  private long expiryMismatch;
}
