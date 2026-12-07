package com.inventory.plan.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Everything the audit knows about one shop. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditShopDetailResponse {
  private AuditShopRow shop;
  /** Newest first. */
  private List<AuditTermRow> subscriptionHistory;
  /** Every add-on of the shop including revoked and expired ones. */
  private List<AuditAddOnRow> allAddOns;
  private AuditReferralInfo referral;
  private AuditWalletBalances wallet;
}
