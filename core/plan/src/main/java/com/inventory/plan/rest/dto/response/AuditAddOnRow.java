package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.ShopAddOnSource;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One live add-on of a shop on the audit pages. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditAddOnRow {
  private String code;
  private String name;
  private int quantity;
  private int grantedQuantity;
  private Integer remainingCredits;
  /** When it begins to count; null means from purchase. In the future: bought, not started yet. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private Instant startsAt;
  /** Null when it never expires. */
  private Instant expiresAt;
  private Long daysLeft;
  private ShopAddOnSource source;
  /** Set only on the shop detail, where revoked and expired add-ons are listed too. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private Boolean active;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private Instant revokedAt;
}
