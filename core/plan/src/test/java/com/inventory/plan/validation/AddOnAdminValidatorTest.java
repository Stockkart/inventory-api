package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.rest.dto.request.AddOnAdminRequest;
import com.inventory.plan.rest.dto.request.AddOnGrantRequest;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AddOnAdminValidatorTest {

  private final AddOnAdminValidator validator = new AddOnAdminValidator();

  @Test
  void acceptsFeatureSeatAndCreditAddOns() {
    assertThatCode(() -> validator.validateCreate(feature().build())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateCreate(seats().build())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateCreate(AddOnAdminRequest.builder().code("OCR_TOPUP_500").name("500 scans")
        .price(new BigDecimal("199")).billingType(AddOnBillingType.ONE_TIME).grantType(AddOnGrantType.OCR_CREDITS)
        .grantsQuantity(500).stackable(true).build())).doesNotThrowAnyException();
  }

  @Test
  void rejectsInconsistentAddOns() {
    assertInvalid(feature().code("bad code").build());
    assertInvalid(feature().price(BigDecimal.ZERO).build());
    assertInvalid(feature().grantsFeature(null).build());
    assertInvalid(feature().stackable(true).build());
    assertInvalid(feature().billingType(AddOnBillingType.ONE_TIME).build());
    assertInvalid(seats().grantsQuantity(0).build());
    assertInvalid(seats().grantsFeature(PlanFeature.MARKETING).build());
    assertInvalid(seats().maxQuantity(0).build());
    assertInvalid(seats().grantType(null).build());
  }

  @Test
  void grantTypeIsFixedAfterCreate() {
    assertThatThrownBy(() -> validator.validateUpdate("id-1", seats().build(), AddOnGrantType.FEATURE))
        .isInstanceOf(ValidationException.class);
    assertThatCode(() -> validator.validateUpdate("id-1", seats().grantType(null).build(), AddOnGrantType.SEATS))
        .doesNotThrowAnyException();
  }

  @Test
  void manualGrantNeedsShopCodeAndReason() {
    assertThatCode(() -> validator.validateGrant(AddOnGrantRequest.builder().shopId("s").addOnCode("A").reason("goodwill").build()))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validateGrant(AddOnGrantRequest.builder().shopId("s").addOnCode("A").build()))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateGrant(AddOnGrantRequest.builder().addOnCode("A").reason("r").build()))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validateGrant(AddOnGrantRequest.builder().shopId("s").addOnCode("A").reason("r").quantity(0).build()))
        .isInstanceOf(ValidationException.class);
  }

  private void assertInvalid(AddOnAdminRequest request) {
    assertThatThrownBy(() -> validator.validateCreate(request)).isInstanceOf(ValidationException.class);
  }

  private static AddOnAdminRequest.AddOnAdminRequestBuilder feature() {
    return AddOnAdminRequest.builder().code("MARKETING_MODULE").name("Marketing").price(new BigDecimal("1999"))
        .billingType(AddOnBillingType.ANNUAL).grantType(AddOnGrantType.FEATURE).grantsFeature(PlanFeature.MARKETING);
  }

  private static AddOnAdminRequest.AddOnAdminRequestBuilder seats() {
    return AddOnAdminRequest.builder().code("ADDITIONAL_USER").name("Additional user").price(new BigDecimal("500"))
        .billingType(AddOnBillingType.ANNUAL).grantType(AddOnGrantType.SEATS).grantsQuantity(1).stackable(true);
  }

  @Test
  void aFeatureAddOnIsGrantedOnce() {
    AddOnAdminValidator v = new AddOnAdminValidator();
    assertThatThrownBy(() -> v.validateGrantFor(AddOnGrantType.FEATURE, 2)).isInstanceOf(ValidationException.class);
    assertThatCode(() -> v.validateGrantFor(AddOnGrantType.FEATURE, 1)).doesNotThrowAnyException();
    assertThatCode(() -> v.validateGrantFor(AddOnGrantType.OCR_CREDITS, 5)).doesNotThrowAnyException();
  }

  @Test
  void aTimeBoundGrantNeedsAFutureEnd() {
    AddOnAdminValidator v = new AddOnAdminValidator();
    Instant now = Instant.parse("2026-11-21T06:00:00Z");
    assertThatThrownBy(() -> v.validateGrantEnd(null, now)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> v.validateGrantEnd(now, now)).isInstanceOf(ValidationException.class);
    assertThatCode(() -> v.validateGrantEnd(now.plusSeconds(1), now)).doesNotThrowAnyException();
  }

  @Test
  void acceptsAnHrStaffAddOn() {
    assertThatCode(() -> validator.validateCreate(staff().build())).doesNotThrowAnyException();
  }

  @Test
  void staffAddOnNeedsAPlanCode() {
    assertInvalid(staff().planCode(" ").build());
  }

  @Test
  void staffAddOnNeedsTheHrVertical() {
    assertInvalid(staff().verticalId(null).build());
  }

  @Test
  void staffAddOnGrantsExactlyOnePerUnit() {
    assertInvalid(staff().grantsQuantity(2).build());
  }

  @Test
  void staffAddOnIsAnnualAndStackable() {
    assertInvalid(staff().billingType(AddOnBillingType.ONE_TIME).build());
    assertInvalid(staff().stackable(false).build());
  }

  @Test
  void planCodeOnlyOnStaffAddOns() {
    assertInvalid(seats().planCode("HR_BASIC").build());
  }

  @Test
  void verticalMayOnlyBeHrOrEmpty() {
    assertInvalid(seats().verticalId("cafe").build());
  }

  @Test
  void verticalCannotChangeAfterCreate() {
    AddOn stored = AddOn.builder().build();
    assertThatThrownBy(() -> validator.validateScopeUnchanged(seats().verticalId("hr").build(), stored))
        .isInstanceOf(ValidationException.class);
    assertThatCode(() -> validator.validateScopeUnchanged(seats().build(), stored)).doesNotThrowAnyException();
  }

  @Test
  void staffAddOnPlanCannotChangeAfterCreate() {
    AddOn stored = AddOn.builder().verticalId("hr").planCode("HR_BASIC").build();
    assertThatThrownBy(() -> validator.validateScopeUnchanged(staff().planCode("HR_PRO").build(), stored))
        .isInstanceOf(ValidationException.class);
    assertThatCode(() -> validator.validateScopeUnchanged(staff().verticalId(null).planCode(null).build(), stored))
        .doesNotThrowAnyException();
  }

  private static AddOnAdminRequest.AddOnAdminRequestBuilder staff() {
    return AddOnAdminRequest.builder().code("HR_EXTRA_STAFF").name("Extra staff").price(new BigDecimal("100"))
        .billingType(AddOnBillingType.ANNUAL).grantType(AddOnGrantType.STAFF).grantsQuantity(1).stackable(true)
        .verticalId("hr").planCode("HR_BASIC");
  }
}
