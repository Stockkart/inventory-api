package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.response.BrokerSellRightPreviewResponse;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerSellRightPreviewServiceTest {

  @Mock private PlanRepository planRepository;
  @InjectMocks private BrokerSellRightPreviewService service;

  private static BigDecimal d(String v) {
    return new BigDecimal(v);
  }

  private static Plan plan(String arcPrice, String basePrice) {
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setPlanName("Starter");
    plan.setArcPrice(arcPrice == null ? null : d(arcPrice));
    plan.setBasePrice(basePrice == null ? null : d(basePrice));
    return plan;
  }

  @Test
  void aDiscountWithinTheLimitShowsWhatTheShopWouldPay() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("7999", "4999")));

    BrokerSellRightPreviewResponse r = service.preview("starter", d("10"));

    assertThat(r.getPlanName()).isEqualTo("Starter");
    assertThat(r.getPrice()).isEqualByComparingTo("7999");
    assertThat(r.getBasePrice()).isEqualByComparingTo("4999");
    assertThat(r.getDiscount()).isEqualByComparingTo("799.90");
    assertThat(r.getPriceAfter()).isEqualByComparingTo("7199.10");
    assertThat(r.getMaxPercent()).isEqualByComparingTo("37.50");
    assertThat(r.getMaxAmount()).isEqualByComparingTo("3000");
    assertThat(r.isWithinLimit()).isTrue();
  }

  @Test
  void aDiscountAboveTheLimitIsFlaggedWithTheLimit() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("7999", "4999")));

    BrokerSellRightPreviewResponse r = service.preview("STARTER", d("100"));

    assertThat(r.getDiscount()).isEqualByComparingTo("7999");
    assertThat(r.getPriceAfter()).isEqualByComparingTo("0");
    assertThat(r.isWithinLimit()).isFalse();
    assertThat(r.getMaxPercent()).isEqualByComparingTo("37.50");
  }

  @Test
  void aPlanWithoutAPriceSaysSo() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan(null, null)));

    BrokerSellRightPreviewResponse r = service.preview("STARTER", d("10"));

    assertThat(r.getMessage()).isEqualTo("This plan has no price yet");
    assertThat(r.getDiscount()).isNull();
  }

  @Test
  void anUnknownPlanOrAnOutOfRangePercentIsRefused() {
    when(planRepository.findByCode("NOPE")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.preview("NOPE", d("10"))).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.preview("STARTER", d("101")))
        .isInstanceOf(ValidationException.class).hasMessage("A discount must be between 0% and 100%");
    assertThatThrownBy(() -> service.preview("STARTER", d("-1")))
        .isInstanceOf(ValidationException.class).hasMessage("A discount must be between 0% and 100%");
  }
}
