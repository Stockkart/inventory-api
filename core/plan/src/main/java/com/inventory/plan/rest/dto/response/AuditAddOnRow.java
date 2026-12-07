package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.ShopAddOnSource;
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
  /** Null when it never expires. */
  private Instant expiresAt;
  private Long daysLeft;
  private ShopAddOnSource source;
}
