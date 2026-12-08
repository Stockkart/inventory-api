package com.inventory.plan.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** utr: the bank transaction reference of the manual payment, 6 to 40 letters or digits. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerWithdrawalPayRequest {

  private String utr;
  private String note;
}
