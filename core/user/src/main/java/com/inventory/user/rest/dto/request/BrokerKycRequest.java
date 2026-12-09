package com.inventory.user.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** Plain Aadhaar and account number arrive here only; excluded from toString so logs never carry them. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"aadhaarNumber", "bankAccountNumber"})
public class BrokerKycRequest {

  private String address;
  private String qualification;
  private String aadhaarNumber;
  private String bankHolderName;
  private String bankName;
  private String bankAccountNumber;
  private String ifsc;
}
