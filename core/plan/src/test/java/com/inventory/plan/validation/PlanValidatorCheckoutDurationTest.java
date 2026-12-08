package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.rest.dto.request.CreatePlanCheckoutRequest;
import com.inventory.plan.rest.dto.request.QuoteRequest;
import com.inventory.plan.utils.CartUtils;
import com.inventory.plan.utils.constants.PricingConstants;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlanValidatorCheckoutDurationTest {

  private final PlanValidator validator = new PlanValidator();

  @Test
  void acceptsYearlyAndOmittedDuration() {
    assertThatCode(() -> validator.validateCreateCheckoutRequest("shop-1", request(12), null))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateCreateCheckoutRequest("shop-1", request(null), null))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 6, 24, 120})
  void rejectsDurationsTheAnnualPriceDoesNotCover(int months) {
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", request(months), null))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void acceptsPlanCodeInsteadOfPlanId() {
    CreatePlanCheckoutRequest request = agreed();
    request.setPlanCode("GROWTH");
    assertThatCode(() -> validator.validateCreateCheckoutRequest("shop-1", request, "key-1"))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsMissingPlanAndBadIdempotencyKeys() {
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", agreed(), null))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", request(null), " "))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", request(null), "k".repeat(101)))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void acceptsAnAddOnOnlyCartWhateverItsDuration() {
    CreatePlanCheckoutRequest request = agreed();
    request.setAddOns(List.of(new QuoteRequest.AddOnLine("OCR_TOPUP_500", 1)));
    request.setDurationMonths(1);

    assertThatCode(() -> validator.validateCreateCheckoutRequest("shop-1", request, "key-1"))
        .doesNotThrowAnyException();
  }

  /** A voucher never adds an add-on (owner decision 2026-11-30), so on its own it is an empty cart. */
  @Test
  void rejectsAVoucherOnlyCartWithNoPlan() {
    CreatePlanCheckoutRequest request = agreed();
    request.setVoucherCodes(List.of("MKT-FREE"));

    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", request, "key-1"))
        .isInstanceOf(ValidationException.class).hasMessage(PricingConstants.MSG_EMPTY_CART);
    assertThat(CartUtils.isAddOnOnly(request)).isFalse();
  }

  @Test
  void rejectsACartWithNeitherPlanNorAddOns() {
    CreatePlanCheckoutRequest request = agreed();
    request.setAddOns(List.of());

    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", request, null))
        .isInstanceOf(ValidationException.class).hasMessage(PricingConstants.MSG_EMPTY_CART);
  }

  /** These tests are about the cart and the duration, so the no-refund agreement is always ticked. */
  private static CreatePlanCheckoutRequest agreed() {
    CreatePlanCheckoutRequest request = new CreatePlanCheckoutRequest();
    request.setAcceptedTerms(true);
    return request;
  }

  private static CreatePlanCheckoutRequest request(Integer months) {
    CreatePlanCheckoutRequest request = agreed();
    request.setPlanId("plan-1");
    request.setDurationMonths(months);
    return request;
  }
}
