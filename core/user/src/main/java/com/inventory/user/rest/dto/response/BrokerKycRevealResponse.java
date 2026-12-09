package com.inventory.user.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** The only place full Aadhaar and account numbers leave the system; never log it. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"aadhaarNumber", "bankAccountNumber"})
public class BrokerKycRevealResponse {

  private String aadhaarNumber;
  private String bankAccountNumber;
}
