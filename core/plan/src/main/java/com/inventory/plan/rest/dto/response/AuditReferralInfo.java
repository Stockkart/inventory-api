package com.inventory.plan.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Who referred the shop, and the shops it referred. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditReferralInfo {
  /** Name of the referring shop; null when none is resolved. */
  private String referredBy;
  private List<AuditReferredShop> referredShops;
}
