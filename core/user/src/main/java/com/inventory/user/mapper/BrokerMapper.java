package com.inventory.user.mapper;

import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.rest.dto.response.BrokerResponse;

/** Static like {@link AdminUserMapper}. Builds masks from the stored last four digits only. */
public final class BrokerMapper {

  private BrokerMapper() {
  }

  public static BrokerResponse toResponse(BrokerUser b) {
    return BrokerResponse.builder()
        .id(b.getId())
        .email(b.getEmail())
        .name(b.getName())
        .phone(b.getPhone())
        .status(b.getStatus())
        .statusReason(b.getStatusReason())
        .parentBrokerId(b.getParentBrokerId())
        .level(b.getAncestorIds() == null ? 0 : b.getAncestorIds().size())
        .withdrawalsBlocked(b.isWithdrawalsBlocked())
        .kyc(BrokerResponse.Kyc.builder()
            .address(b.getAddress())
            .qualification(b.getQualification())
            .aadhaarMasked(b.getAadhaarLast4() == null ? null : "XXXX-XXXX-" + b.getAadhaarLast4())
            .bankHolderName(b.getBankHolderName())
            .bankName(b.getBankName())
            .bankAccountMasked(b.getBankAccountLast4() == null ? null : "••••" + b.getBankAccountLast4())
            .ifsc(b.getIfsc())
            .submittedAt(b.getKycSubmittedAt())
            .build())
        .build();
  }
}
