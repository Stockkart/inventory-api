package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A shop's wallet balances; all zero when it has no wallet. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditWalletBalances {
  private BigDecimal available;
  private BigDecimal reserved;
  private BigDecimal outstandingClawback;
}
