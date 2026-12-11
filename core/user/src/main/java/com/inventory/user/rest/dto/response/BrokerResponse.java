package com.inventory.user.rest.dto.response;

import com.inventory.user.api.BrokerStatus;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A broker as admin or the broker itself sees it. KYC numbers are masked, never decrypted. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerResponse {

  private String id;
  private String email;
  private String name;
  private String phone;
  private BrokerStatus status;
  private String statusReason;
  private String parentBrokerId;
  /** Depth in the broker tree: 0 for top-level, 1 for a child, 2 for a sub-child. */
  private int level;
  private boolean withdrawalsBlocked;
  private Kyc kyc;
  /** Set only when no invite email could be sent, so the inviter can copy it. */
  private String inviteLink;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Kyc {
    private String address;
    private String qualification;
    private String aadhaarMasked;
    private String bankHolderName;
    private String bankName;
    private String bankAccountMasked;
    private String ifsc;
    private Instant submittedAt;
  }
}
