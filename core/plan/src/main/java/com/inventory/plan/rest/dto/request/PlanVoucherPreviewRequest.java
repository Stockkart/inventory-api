package com.inventory.plan.rest.dto.request;

import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.domain.model.VoucherType;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What the admin has typed so far for a plan voucher; nothing is saved. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlanVoucherPreviewRequest {

  private String planCode;
  private VoucherType type;
  private BigDecimal value;
  /** The broker this HR plan voucher pays; null means no broker cut. The three cut fields go together. */
  private String cutBrokerId;
  /** Null means no broker cut. */
  private BrokerCutType cutType;
  /** Percent, or rupees; null means no broker cut. */
  private BigDecimal cutValue;
}
