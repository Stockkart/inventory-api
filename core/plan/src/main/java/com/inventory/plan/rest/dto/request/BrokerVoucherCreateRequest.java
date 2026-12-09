package com.inventory.plan.rest.dto.request;

import com.inventory.plan.domain.model.VoucherType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A broker's plan voucher: one code per call. The API refuses anything outside the broker's rights. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerVoucherCreateRequest {

  private String planCode;
  private VoucherType type;
  private BigDecimal value;
  private Integer maxRedemptions;
  private Instant validFrom;
  private Instant validTo;
  private String note;
}
