package com.inventory.plan.service.api;

import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.utils.PlanVoucherPricing;
import com.inventory.user.api.port.PlanDiscountLimitPort;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PlanDiscountLimitPortImpl implements PlanDiscountLimitPort {

  @Autowired
  private PlanRepository planRepository;

  @Override
  public Optional<BigDecimal> maxDiscountPercent(String planCode) {
    return planRepository.findByCode(planCode)
        .filter(PlanDiscountLimitPortImpl::hasPrice)
        .map(PlanVoucherPricing::maxPercent);
  }

  private static boolean hasPrice(Plan plan) {
    BigDecimal price = PlanVoucherPricing.planPrice(plan);
    return price != null && price.signum() > 0;
  }
}
