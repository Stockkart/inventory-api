package com.inventory.plan.rest.dto.response;

import com.inventory.plan.service.audit.ShopDisplayStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One shop on the admin audit list; every figure is computed by the API. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditShopRow {
  private String shopId;
  private String shopName;
  private String shopState;
  /** The shop's business type; null when it has none saved. */
  private String verticalId;
  private String shopPhone;
  private String shopEmail;
  private String ownerName;
  private String ownerPhone;
  private String ownerEmail;
  private ShopDisplayStatus status;
  private String planCode;
  private String planName;
  /** The subscription's expiry; the shop's own date when the subscription row is missing. */
  private Instant expiresAt;
  private boolean expiryMismatch;
  /** IST calendar days to expiry, negative when expired; null without an expiry. */
  private Long daysLeft;
  private Instant lastPaidAt;
  private BigDecimal lastPaidAmount;
  /** Cash plus wallet, GST included, after refunds. */
  private BigDecimal lifetimePaid;
  private BigDecimal lifetimePaidCash;
  private BigDecimal lifetimePaidWallet;
  private BigDecimal walletAvailable;
  private List<AuditAddOnRow> activeAddOns;
}
