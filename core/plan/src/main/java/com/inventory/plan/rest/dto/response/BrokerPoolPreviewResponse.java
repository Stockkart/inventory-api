package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What one sale of a plan would put in the broker pool under a pool rule, GST taken out first. Amounts
 * are null and {@code message} says why when the plan cannot pay a broker.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerPoolPreviewResponse {

  private String planCode;
  private String planName;
  /** What the shop pays, GST included. */
  private BigDecimal shopPays;
  /** The plan's base price, GST included. */
  private BigDecimal basePrice;
  private BigDecimal gstRatePercent;
  private BigDecimal saleExGst;
  private BigDecimal baseExGst;
  /** The sale above the base price, both before GST; what Margin % is taken of (0 when the sale is below it). */
  private BigDecimal aboveBase;
  private BigDecimal margin;
  private BigDecimal payment;
  /** Held until an admin signs off the shop's training. */
  private BigDecimal training;
  private BigDecimal total;
  private String message;
}
