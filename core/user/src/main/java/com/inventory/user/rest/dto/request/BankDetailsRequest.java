package com.inventory.user.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** New bank details for a broker; the plain account number is excluded from toString so logs never carry it. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "bankAccountNumber")
public class BankDetailsRequest {

  private String bankHolderName;
  private String bankName;
  private String bankAccountNumber;
  private String ifsc;
}
