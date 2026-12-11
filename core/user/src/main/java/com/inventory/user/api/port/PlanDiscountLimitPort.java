package com.inventory.user.api.port;

import java.math.BigDecimal;
import java.util.Optional;

/** Answered by the plan module, which holds plan prices: the most a voucher may take off a plan. */
public interface PlanDiscountLimitPort {

  /**
   * Highest percent of the plan's yearly price that can be given without taking the plan below its
   * base price (rounded down); empty when the plan is unknown or has no price.
   */
  Optional<BigDecimal> maxDiscountPercent(String planCode);
}
