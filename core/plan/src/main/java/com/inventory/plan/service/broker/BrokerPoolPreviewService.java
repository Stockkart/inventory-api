package com.inventory.plan.service.broker;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.response.BrokerPoolPreviewResponse;
import com.inventory.plan.utils.BrokerPoolCalculator;
import com.inventory.plan.utils.BrokerPoolCalculator.Pool;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.PoolRule;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** A worked example for the admin's pool rule form: the same maths a real sale uses, nothing is saved. */
@Service
public class BrokerPoolPreviewService {

  static final String NO_BASE_PRICE = "This plan has no base price yet, so no broker would be paid on it";

  @Autowired
  private PlanRepository planRepository;
  @Autowired
  private BrokerRulesApi rulesApi;

  @Value("${plan.gst-rate-percent:18}")
  BigDecimal defaultGstRatePercent = new BigDecimal("18");

  /** @param shopPays what the shop pays with GST; null means the plan's yearly price */
  public BrokerPoolPreviewResponse preview(String planCode, PoolRule rule, BigDecimal shopPays) {
    PoolRule checked = rulesApi.validatedPool(rule);
    Plan plan = planRepository.findByCode(planCode == null ? "" : planCode.trim().toUpperCase(Locale.ROOT))
        .orElseThrow(() -> new ValidationException("Choose a plan"));
    BigDecimal paid = shopPays != null ? shopPays : plan.getArcPrice();
    if (paid == null || paid.signum() <= 0) {
      throw new ValidationException("The price the shop pays must be more than zero");
    }
    BrokerPoolPreviewResponse.BrokerPoolPreviewResponseBuilder out = BrokerPoolPreviewResponse.builder()
        .planCode(plan.getCode()).planName(plan.getPlanName()).shopPays(paid).basePrice(plan.getBasePrice())
        .gstRatePercent(defaultGstRatePercent);
    if (plan.getBasePrice() == null) {
      return out.message(NO_BASE_PRICE).build();
    }
    BigDecimal s = BrokerPoolCalculator.exGst(paid, defaultGstRatePercent);
    BigDecimal b = BrokerPoolCalculator.exGst(plan.getBasePrice(), defaultGstRatePercent);
    Pool pool = BrokerPoolCalculator.pool(s, b, checked);
    return out.saleExGst(s).baseExGst(b).aboveBase(s.subtract(b).max(BigDecimal.ZERO)).margin(pool.margin()).payment(pool.payment()).training(pool.training())
        .total(pool.total()).build();
  }
}
