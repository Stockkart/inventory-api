package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.ShopCreditSource;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One wallet ledger entry of the admin wallet audit, as stored plus the shop name and links. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditWalletRow {
  private String entryId;
  private String referenceId;
  private Instant createdAt;
  private String shopId;
  private String shopName;
  private ShopCreditSource source;
  private String sourceId;
  private BigDecimal amount;
  private BigDecimal availableDelta;
  private BigDecimal reservedDelta;
  private BigDecimal outstandingDelta;
  private BigDecimal availableAfter;
  private BigDecimal reservedAfter;
  private BigDecimal outstandingAfter;
  private String note;
  private String createdByUserId;
  /** The plan order, for order reservation, release, redemption and refund entries; else null. */
  private String linkedOrderId;
  /** The referral reward behind a {@code REFERRAL_REWARD} or {@code CLAWBACK} entry; else null. */
  private Referral referral;

  /** {@code refereeShopName} is null when the shop is unknown; {@code status} is the reward status. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Referral {
    private String refereeShopName;
    private String status;
  }
}
