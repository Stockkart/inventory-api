package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import com.inventory.user.api.BrokerDirectory.BankSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** brokerName is filled on the admin list only. The bank account is always masked. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerWithdrawalResponse {

  private String id;
  private String brokerId;
  private String brokerName;
  private BigDecimal amount;
  private BrokerWithdrawalStatus status;
  private BankSnapshot bankSnapshot;
  private BigDecimal tdsPercent;
  private BigDecimal tdsAmount;
  private BigDecimal netPayable;
  private String utr;
  private String rejectReason;
  private Instant requestedAt;
  private Instant decidedAt;
}
