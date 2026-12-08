package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.rest.dto.request.CreatePlanCheckoutRequest;
import org.junit.jupiter.api.Test;

/** Checkout needs the shop's "all payments are final" agreement (owner, 8 Dec 2026). */
class PlanValidatorCheckoutTermsTest {

  private static final String MESSAGE = "Please accept the Terms and Refund Policy to continue. "
      + "Refresh the page if you do not see the agreement box.";

  private final PlanValidator validator = new PlanValidator();

  private static CreatePlanCheckoutRequest plan(Boolean acceptedTerms) {
    CreatePlanCheckoutRequest request = new CreatePlanCheckoutRequest();
    request.setPlanCode("STARTER");
    request.setAcceptedTerms(acceptedTerms);
    return request;
  }

  @Test
  void rejectsACheckoutWithoutTheAgreement() {
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", plan(null), "key-1"))
        .isInstanceOf(ValidationException.class)
        .hasMessage(MESSAGE);
  }

  @Test
  void rejectsACheckoutWhoseAgreementIsUnticked() {
    assertThatThrownBy(() -> validator.validateCreateCheckoutRequest("shop-1", plan(false), "key-1"))
        .isInstanceOf(ValidationException.class)
        .hasMessage(MESSAGE);
  }

  @Test
  void acceptsACheckoutWithTheAgreement() {
    assertThatCode(() -> validator.validateCreateCheckoutRequest("shop-1", plan(true), "key-1"))
        .doesNotThrowAnyException();
  }
}
