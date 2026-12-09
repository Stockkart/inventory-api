package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerBalanceResponse {

  private BigDecimal available;
  private BigDecimal heldTraining;
  private BigDecimal heldReview;
  private BigDecimal reversedTotal;
  private BigDecimal withdrawalPending;
  private BigDecimal withdrawnTotal;
  private BigDecimal debt;
}
