package com.inventory.plan.rest.dto.response;

import com.inventory.plan.domain.model.VoucherType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A broker's own voucher as the broker sees it. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerVoucherResponse {

  private String id;
  private String code;
  private String planCode;
  private String planName;
  private VoucherType type;
  private BigDecimal value;
  private Integer maxRedemptions;
  private int reservedCount;
  private int redemptionCount;
  private Instant validFrom;
  private Instant validTo;
  private boolean active;
  private String note;
  private Instant createdAt;
}
