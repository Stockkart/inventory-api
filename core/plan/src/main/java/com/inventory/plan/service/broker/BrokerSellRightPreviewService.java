package com.inventory.plan.service.broker;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.response.BrokerSellRightPreviewResponse;
import com.inventory.plan.utils.PlanVoucherPricing;
import com.inventory.user.api.BrokerRulesApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** A worked example for a sell right: its percent of the room above the base price, nothing is saved. */
@Service
public class BrokerSellRightPreviewService {

  static final String NO_PRICE = "This plan has no price yet";
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  @Autowired
  private PlanRepository planRepository;
  @Autowired
  private BrokerRulesApi brokerRulesApi;

  /** One example per right the broker really holds (its parents' limits already applied). */
  public List<BrokerSellRightPreviewResponse> previewOwn(String brokerId) {
    return brokerRulesApi.effectiveSellRights(brokerId).stream()
        .map(r -> preview(r.planCode(), r.maxDiscountPercent())).toList();
  }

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
    BigDecimal room = PlanVoucherPricing.room(plan);
    BigDecimal discount = room.multiply(maxDiscountPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    BigDecimal shown = price.setScale(2, RoundingMode.HALF_UP);
    return out.price(shown).basePrice(plan.getBasePrice() == null ? null : plan.getBasePrice().setScale(2, RoundingMode.HALF_UP))
        .maxAmount(room).discount(discount).priceAfter(shown.subtract(discount)).build();
  }
}
