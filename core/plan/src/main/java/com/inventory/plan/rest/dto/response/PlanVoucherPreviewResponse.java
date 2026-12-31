package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Live figures for a plan voucher before it is created. {@code message} is null when allowed. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlanVoucherPreviewResponse {

  private String planCode;
  private String planName;
  private BigDecimal price;
  private BigDecimal discount;
  private BigDecimal priceAfter;
  private BigDecimal basePrice;
  private BigDecimal floor;
  private BigDecimal maxFlat;
  private BigDecimal maxPercent;
  private boolean allowed;
  private String message;
  /** What the broker gets, held to {@link #cutMax}. The cut fields are null when no cut was asked for. */
  private BigDecimal cutAmount;
  /** The largest cut that keeps the plan at its base price, without GST. */
  private BigDecimal cutMax;
  private Boolean cutAllowed;
  /** Null when the cut is allowed or none was asked for. */
  private String cutMessage;
}
