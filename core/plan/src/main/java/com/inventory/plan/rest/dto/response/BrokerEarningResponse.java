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
public class BrokerEarningResponse {

  private String rowId;
  private String orderId;
  private String shopId;
  private BrokerPart part;
  private BigDecimal amount;
  private BrokerRowStatus status;
  private Instant createdAt;
}
