package com.inventory.user.rest.dto.request;

import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Move a broker with its branch. A null parent makes it top-level (pool rule needed); otherwise a commission rule is needed. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerMoveRequest {

  private String newParentBrokerId;
  private CommissionRule commissionRule;
  private PoolRule poolRule;
  private String reason;
}
