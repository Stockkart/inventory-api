package com.inventory.user.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A requested KYC change (address, qualification, Aadhaar, bank). A requested field is null when not asked for; the
 * current* fields show the live values. Aadhaar and accounts are masked; brokerName is filled on the admin list.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerBankChangeResponse {

  private String id;
  private String brokerId;
  private String brokerName;
  private String address;
  private String qualification;
  private String aadhaarMasked;
  private String holderName;
  private String bankName;
  private String accountMasked;
  private String ifsc;
  private String status;
  private String rejectReason;
  private Instant requestedAt;
  private Instant decidedAt;
  private String currentAddress;
  private String currentQualification;
  private String currentAadhaarMasked;
  private String currentHolderName;
  private String currentBankName;
  private String currentAccountMasked;
  private String currentIfsc;
}
