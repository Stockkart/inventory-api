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
public class BrokerLedgerRowResponse {

  private String id;
  private String orderId;
  private String shopId;
  private String brokerId;
  private BrokerPart part;
  private BrokerRowKind kind;
  private BigDecimal amount;
  private String refRowId;
  private String step;
  private BrokerRowState state;
  private String note;
  private Map<String, Object> snapshot;
  private Instant createdAt;
  private String createdByType;
  private String createdById;
}
