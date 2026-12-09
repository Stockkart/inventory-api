package com.inventory.user.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A broker's request to change submitted KYC details. Every field is optional; the four bank fields go together.
 * Aadhaar and account numbers are excluded from toString so logs never carry them.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"aadhaarNumber", "bankAccountNumber"})
public class KycChangeRequest {

  private String address;
  private String qualification;
  private String aadhaarNumber;
  private String bankHolderName;
  private String bankName;
  private String bankAccountNumber;
  private String ifsc;
}
