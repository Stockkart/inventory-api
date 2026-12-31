package com.inventory.plan.rest.dto.request;

import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Creates one voucher with a chosen {@code code}, or {@code count} vouchers with generated codes
 * ({@code prefix}-XXXXXX) that share every other setting.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VoucherGenerateRequest {

  private String code;
  private Integer count;
  private String prefix;
  /** Null means ADD_ON, so clients that predate plan vouchers keep working. */
  private VoucherTarget target;
  private String addOnCode;
  private String planCode;
  private VoucherType type;
  private BigDecimal value;
  /** The broker this HR plan voucher pays; null means no broker cut. The three cut fields go together. */
  private String cutBrokerId;
  /** Null means no broker cut. */
  private BrokerCutType cutType;
  /** Percent, or rupees; null means no broker cut. */
  private BigDecimal cutValue;
  private Integer quantity;
  private Integer maxRedemptions;
  private boolean singleUsePerShop;
  private String issuedToShopId;
  private Instant validFrom;
  private Instant validTo;
  private String note;
}
