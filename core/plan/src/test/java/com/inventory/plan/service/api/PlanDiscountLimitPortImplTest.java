package com.inventory.plan.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlanDiscountLimitPortImplTest {

  @Mock private PlanRepository planRepository;
  @InjectMocks private PlanDiscountLimitPortImpl port;

  private static Plan plan(String arcPrice, String basePrice) {
    Plan plan = new Plan();
    plan.setArcPrice(arcPrice == null ? null : new BigDecimal(arcPrice));
    plan.setBasePrice(basePrice == null ? null : new BigDecimal(basePrice));
    return plan;
  }

  @Test
  void isThePercentThatKeepsThePlanAtItsBasePriceRoundedDown() {
    // 7,999 with a base price of 4,999: Rs 3,000 of room is 37.50% (37.5047...)
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("7999", "4999")));

    assertThat(port.maxDiscountPercent("STARTER")).contains(new BigDecimal("37.50"));
  }

  @Test
  void withoutABasePriceTheFloorIsOneRupee() {
    when(planRepository.findByCode("PRO")).thenReturn(Optional.of(plan("1000", null)));

    assertThat(port.maxDiscountPercent("PRO")).contains(new BigDecimal("99.90"));
  }

  @Test
  void isEmptyForAnUnknownPlanOrOneWithoutAPrice() {
    when(planRepository.findByCode("NOPE")).thenReturn(Optional.empty());
    when(planRepository.findByCode("FREE")).thenReturn(Optional.of(plan(null, null)));

    assertThat(port.maxDiscountPercent("NOPE")).isEmpty();
    assertThat(port.maxDiscountPercent("FREE")).isEmpty();
  }
}
