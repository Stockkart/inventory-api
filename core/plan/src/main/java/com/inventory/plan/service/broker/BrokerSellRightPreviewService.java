package com.inventory.plan.service.broker;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.response.BrokerSellRightPreviewResponse;
import com.inventory.plan.utils.PlanVoucherCheck;
import com.inventory.plan.utils.PlanVoucherPricing;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** A worked example for a sell right: the same discount and floor maths a voucher uses, nothing is saved. */
@Service
public class BrokerSellRightPreviewService {

  static final String NO_PRICE = "This plan has no price yet";
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  @Autowired
  private PlanRepository planRepository;

  public BrokerSellRightPreviewResponse preview(String planCode, BigDecimal maxDiscountPercent) {
    if (maxDiscountPercent == null || maxDiscountPercent.signum() < 0 || maxDiscountPercent.compareTo(HUNDRED) > 0) {
      throw new ValidationException("A discount must be between 0% and 100%");
    }
    Plan plan = planRepository.findByCode(planCode == null ? "" : planCode.trim().toUpperCase(Locale.ROOT))
        .orElseThrow(() -> new ValidationException("Choose a plan"));
    BrokerSellRightPreviewResponse.BrokerSellRightPreviewResponseBuilder out =
        BrokerSellRightPreviewResponse.builder().planCode(plan.getCode()).planName(plan.getPlanName());
    BigDecimal price = PlanVoucherPricing.planPrice(plan);
    if (price == null || price.signum() <= 0) {
      return out.message(NO_PRICE).build();
    }
    PlanVoucherCheck check = PlanVoucherPricing.check(VoucherType.PERCENT_OFF, maxDiscountPercent, plan);
    return out.price(check.price()).basePrice(check.basePrice()).discount(check.discount())
        .priceAfter(check.priceAfter()).maxPercent(check.maxPercent()).maxAmount(check.maxFlat())
        .withinLimit(check.allowed()).build();
  }
}
