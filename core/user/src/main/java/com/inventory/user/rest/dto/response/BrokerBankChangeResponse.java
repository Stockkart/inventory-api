package com.inventory.user.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A requested bank change. Accounts are masked; brokerName and the current* fields are filled on the admin list. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerBankChangeResponse {

  private String id;
  private String brokerId;
  private String brokerName;
  private String holderName;
  private String bankName;
  private String accountMasked;
  private String ifsc;
  private String status;
  private String rejectReason;
  private Instant requestedAt;
  private Instant decidedAt;
  private String currentHolderName;
  private String currentBankName;
  private String currentAccountMasked;
  private String currentIfsc;
}
