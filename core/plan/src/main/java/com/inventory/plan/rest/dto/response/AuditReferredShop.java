package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.ReferralRewardStatus;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A shop this shop referred, with the reward it earned. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditReferredShop {
  private String refereeShopName;
  private BigDecimal rewardAmount;
  private ReferralRewardStatus status;
  private Instant createdAt;
  private Instant creditedAt;
}
