package com.inventory.plan.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The payee account of one withdrawal request, in full. Returned only by the audited admin reveal. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerBankRevealResponse {

  private String holderName;
  private String bankName;
  private String accountNumber;
  private String ifsc;
}
