package com.inventory.plan.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.TermsAcceptance;
import com.inventory.plan.rest.dto.response.AdminPlanOrderResponse;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class PlanOrderAdminMapperTest {

  private final PlanOrderAdminMapper mapper = Mappers.getMapper(PlanOrderAdminMapper.class);

  @Test
  void showsWhenAndUnderWhichTermsTheShopAgreedToNoRefunds() {
    Instant at = Instant.parse("2026-12-10T08:30:00Z");
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setTermsAcceptance(TermsAcceptance.builder()
        .acceptedAt(at).userId("user-1").termsVersion("2026-12-08").clientIp("203.0.113.7").build());

    AdminPlanOrderResponse response = mapper.toResponse(order);

    assertThat(response.getTermsAcceptedAt()).isEqualTo(at);
    assertThat(response.getTermsVersion()).isEqualTo("2026-12-08");
  }

  @Test
  void anOrderFromBeforeTheAgreementWasRequiredHasNone() {
    AdminPlanOrderResponse response = mapper.toResponse(new PlanPaymentOrder());

    assertThat(response.getTermsAcceptedAt()).isNull();
    assertThat(response.getTermsVersion()).isNull();
  }
}
