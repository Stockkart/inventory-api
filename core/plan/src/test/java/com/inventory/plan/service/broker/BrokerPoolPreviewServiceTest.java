package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.response.BrokerPoolPreviewResponse;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.PoolRule;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerPoolPreviewServiceTest {

  @Mock private PlanRepository planRepository;
  @Mock private BrokerRulesApi rulesApi;
  @InjectMocks private BrokerPoolPreviewService service;

  private static BigDecimal d(String v) {
    return new BigDecimal(v);
  }

  private static PoolRule rule(String margin, String payment, String training) {
    return new PoolRule(d(margin), d(payment), d(training));
  }

  private static Plan plan(String code, String name, String arcPrice, String basePrice) {
    Plan plan = new Plan();
    plan.setCode(code);
    plan.setPlanName(name);
    plan.setArcPrice(d(arcPrice));
    plan.setBasePrice(basePrice == null ? null : d(basePrice));
    return plan;
  }

  @BeforeEach
  void plan() {
    service.defaultGstRatePercent = d("18");
    // 1180 and 590 with 18% GST are 1000 and 500 before GST
    lenient().when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("STARTER", "Starter", "1180", "590")));
  }

  @Test
  void splitsTheListPriceIntoMarginPaymentAndTraining() {
    PoolRule checked = rule("10.00", "50.00", "20.00");
    when(rulesApi.validatedPool(rule("10", "50", "20"))).thenReturn(checked);

    BrokerPoolPreviewResponse r = service.preview("starter", rule("10", "50", "20"), null);

    assertThat(r.getPlanName()).isEqualTo("Starter");
    assertThat(r.getShopPays()).isEqualByComparingTo("1180");
    assertThat(r.getSaleExGst()).isEqualByComparingTo("1000");
    assertThat(r.getBaseExGst()).isEqualByComparingTo("500");
    assertThat(r.getAboveBase()).isEqualByComparingTo("500");
    assertThat(r.getMargin()).isEqualByComparingTo("50");
    assertThat(r.getPayment()).isEqualByComparingTo("250");
    assertThat(r.getTraining()).isEqualByComparingTo("100");
    assertThat(r.getTotal()).isEqualByComparingTo("400");
    assertThat(r.getMessage()).isNull();
  }

  @Test
  void aDiscountedPriceShrinksTheMargin() {
    PoolRule checked = rule("10.00", "50.00", "20.00");
    when(rulesApi.validatedPool(rule("10", "50", "20"))).thenReturn(checked);

    BrokerPoolPreviewResponse r = service.preview("STARTER", rule("10", "50", "20"), d("826"));

    assertThat(r.getSaleExGst()).isEqualByComparingTo("700");
    assertThat(r.getAboveBase()).isEqualByComparingTo("200");
    assertThat(r.getMargin()).isEqualByComparingTo("20");
    assertThat(r.getTotal()).isEqualByComparingTo("370");
  }

  @Test
  void aPlanWithoutABasePriceSaysSoInsteadOfGuessing() {
    when(planRepository.findByCode("PRO")).thenReturn(Optional.of(plan("PRO", "Pro", "2360", null)));
    when(rulesApi.validatedPool(rule("10", "50", "20"))).thenReturn(rule("10.00", "50.00", "20.00"));

    BrokerPoolPreviewResponse r = service.preview("PRO", rule("10", "50", "20"), null);

    assertThat(r.getMessage()).isEqualTo("This plan has no base price yet, so no broker would be paid on it");
    assertThat(r.getTotal()).isNull();
  }

  @Test
  void anUnknownPlanIsRefused() {
    when(planRepository.findByCode("NOPE")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.preview("NOPE", rule("10", "50", "20"), null))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void invalidPercentagesAreRefusedWithTheRulesOwnMessage() {
    when(rulesApi.validatedPool(rule("10", "100", "20")))
        .thenThrow(new ValidationException("Payment and training bonus together cannot be more than 100%"));

    assertThatThrownBy(() -> service.preview("STARTER", rule("10", "100", "20"), null))
        .hasMessage("Payment and training bonus together cannot be more than 100%");
  }
}
