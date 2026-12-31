package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.rest.dto.request.PlanVoucherPreviewRequest;
import com.inventory.plan.rest.dto.request.VoucherGenerateRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class VoucherAdminValidatorTest {

  private final VoucherAdminValidator validator = new VoucherAdminValidator();

  @Test
  void acceptsSingleAndBulkVouchers() {
    assertThatCode(() -> validator.validateGenerate(base().code("MKT-9F3K2P").build())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateGenerate(base().count(200).prefix("DIWALI").build())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateGenerate(base().type(VoucherType.PERCENT_OFF).value(new BigDecimal("25")).build()))
        .doesNotThrowAnyException();
  }

  @Test
  void planPreviewUsesTheSameRulesAsGenerate() {
    assertThatCode(() -> validator.validatePlanPreview(preview(VoucherType.FLAT_OFF, "1000"))).doesNotThrowAnyException();
    assertThatCode(() -> validator.validatePlanPreview(preview(VoucherType.PERCENT_OFF, "100"))).doesNotThrowAnyException();
    assertPreviewInvalid(preview(VoucherType.FLAT_OFF, "0"));
    assertPreviewInvalid(preview(VoucherType.FLAT_OFF, null));
    assertPreviewInvalid(preview(VoucherType.PERCENT_OFF, "101"));
    assertPreviewInvalid(preview(VoucherType.PERCENT_OFF, "0"));
    assertPreviewInvalid(preview(VoucherType.FREE_ADDON, null));
    assertPreviewInvalid(preview(null, "10"));
    assertPreviewInvalid(PlanVoucherPreviewRequest.builder().type(VoucherType.FLAT_OFF).value(BigDecimal.TEN).build());
    assertPreviewInvalid(null);
  }

  private static PlanVoucherPreviewRequest preview(VoucherType type, String value) {
    return PlanVoucherPreviewRequest.builder().planCode("STARTER").type(type)
        .value(value == null ? null : new BigDecimal(value)).build();
  }

  private void assertPreviewInvalid(PlanVoucherPreviewRequest request) {
    assertThatThrownBy(() -> validator.validatePlanPreview(request)).isInstanceOf(ValidationException.class);
  }

  @Test
  void rejectsBadVouchers() {
    assertInvalid(base().code("MKT-1").count(2).build());
    assertInvalid(base().count(501).build());
    assertInvalid(base().code("bad code!").build());
    assertInvalid(base().prefix("toolongprefix").build());
    assertInvalid(base().addOnCode(null).build());
    assertInvalid(base().value(BigDecimal.ONE).build());
    assertInvalid(base().type(VoucherType.PERCENT_OFF).value(new BigDecimal("101")).build());
    assertInvalid(base().type(VoucherType.FLAT_OFF).build());
    assertInvalid(base().maxRedemptions(0).build());
    assertInvalid(base().quantity(0).build());
    assertInvalid(base().validFrom(Instant.parse("2026-10-01T00:00:00Z")).validTo(Instant.parse("2026-09-01T00:00:00Z")).build());
  }

  @Test
  void acceptsPlanVoucher() {
    assertThatCode(() -> validator.validateGenerate(planBase().build())).doesNotThrowAnyException();
    assertThatCode(() -> validator.validateGenerate(planBase().type(VoucherType.PERCENT_OFF).value(new BigDecimal("25")).build()))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsBadPlanVouchers() {
    assertInvalid(planBase().planCode(null).build());
    assertInvalid(planBase().addOnCode("MARKETING_MODULE").build());
    assertInvalid(planBase().type(VoucherType.FREE_ADDON).value(null).build());
    assertInvalid(planBase().quantity(1).build());
    assertInvalid(planBase().quantity(0).build());
  }

  @Test
  void rejectsAddOnVoucherWithPlanCode() {
    assertInvalid(base().planCode("STARTER").build());
  }

  @Test
  void aFlatDiscountHasAtMostTwoDecimals() {
    assertThatCode(() -> validator.validateGenerate(base().type(VoucherType.FLAT_OFF).value(new BigDecimal("99.50")).build()))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validateGenerate(base().type(VoucherType.FLAT_OFF).value(new BigDecimal("10.000")).build()))
        .doesNotThrowAnyException();
    assertInvalid(base().type(VoucherType.FLAT_OFF).value(new BigDecimal("0.001")).build());
  }

  @Test
  void pagesAreBounded() {
    assertThatCode(() -> validator.validatePage(null, null)).doesNotThrowAnyException();
    assertThatCode(() -> validator.validatePage(3, 500)).doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validatePage(-1, 10)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validatePage(0, 501)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.validatePage(0, 0)).isInstanceOf(ValidationException.class);
  }

  private void assertInvalid(VoucherGenerateRequest request) {
    assertThatThrownBy(() -> validator.validateGenerate(request)).isInstanceOf(ValidationException.class);
  }

  private static VoucherGenerateRequest.VoucherGenerateRequestBuilder base() {
    return VoucherGenerateRequest.builder().addOnCode("MARKETING_MODULE").type(VoucherType.FREE_ADDON);
  }

  private static VoucherGenerateRequest.VoucherGenerateRequestBuilder planBase() {
    return VoucherGenerateRequest.builder()
        .target(VoucherTarget.PLAN)
        .planCode("STARTER")
        .type(VoucherType.FLAT_OFF)
        .value(BigDecimal.valueOf(1000));
  }

  @Test
  void aBrokerCutIsAllOrNothing() {
    assertThatCode(() -> validator.validateGenerate(cut("b1", BrokerCutType.FLAT, "500").build()))
        .doesNotThrowAnyException();
    assertInvalid(cut(null, BrokerCutType.FLAT, "500").build());
    assertInvalid(cut(" ", BrokerCutType.FLAT, "500").build());
    assertInvalid(cut("b1", null, "500").build());
    assertInvalid(cut("b1", BrokerCutType.FLAT, null).build());
    assertPreviewInvalid(PlanVoucherPreviewRequest.builder().planCode("HR_SALARY").type(VoucherType.FLAT_OFF)
        .value(BigDecimal.TEN).cutBrokerId("b1").build());
  }

  @Test
  void aBrokerCutStaysWithinItsBounds() {
    assertThatCode(() -> validator.validateGenerate(cut("b1", BrokerCutType.PERCENT, "100").build()))
        .doesNotThrowAnyException();
    assertInvalid(cut("b1", BrokerCutType.PERCENT, "0").build());
    assertInvalid(cut("b1", BrokerCutType.PERCENT, "100.01").build());
    assertInvalid(cut("b1", BrokerCutType.PERCENT, "1e-600000000").build());
    assertInvalid(cut("b1", BrokerCutType.FLAT, "0").build());
    assertInvalid(cut("b1", BrokerCutType.FLAT, "-1").build());
    assertInvalid(cut("b1", BrokerCutType.FLAT, "0.001").build());
  }

  @Test
  void anAddOnVoucherCannotCarryACut() {
    assertInvalid(base().cutBrokerId("b1").cutType(BrokerCutType.FLAT).cutValue(BigDecimal.TEN).build());
  }

  @Test
  void aZeroDiscountNeedsACut() {
    for (VoucherType type : List.of(VoucherType.FLAT_OFF, VoucherType.PERCENT_OFF)) {
      assertThatCode(() -> validator.validateGenerate(
          cut("b1", BrokerCutType.FLAT, "500").type(type).value(BigDecimal.ZERO).build())).doesNotThrowAnyException();
      assertInvalid(planBase().type(type).value(BigDecimal.ZERO).build());
      assertInvalid(cut("b1", BrokerCutType.FLAT, "500").type(type).value(new BigDecimal("-1")).build());
      assertInvalid(cut("b1", BrokerCutType.FLAT, "500").type(type).value(null).build());
    }
  }

  @Test
  void onlyAnHrPlanWithABasePriceCarriesACut() {
    Plan plan = new Plan();
    plan.setVerticalId("hr");
    plan.setArcPrice(new BigDecimal("2000"));
    plan.setBasePrice(new BigDecimal("1410"));
    assertThatCode(() -> validator.validateCutPlan(plan, BrokerCutType.FLAT, BigDecimal.TEN)).doesNotThrowAnyException();

    plan.setBasePrice(null);
    assertThatThrownBy(() -> validator.validateCutPlan(plan, BrokerCutType.FLAT, BigDecimal.TEN)).isInstanceOf(ValidationException.class);

    plan.setBasePrice(BigDecimal.ZERO);
    assertThatThrownBy(() -> validator.validateCutPlan(plan, BrokerCutType.FLAT, BigDecimal.TEN))
        .isInstanceOf(ValidationException.class);

    plan.setBasePrice(new BigDecimal("1410"));
    plan.setVerticalId(null);
    assertThatThrownBy(() -> validator.validateCutPlan(plan, BrokerCutType.FLAT, BigDecimal.TEN)).isInstanceOf(ValidationException.class);
  }

  private static VoucherGenerateRequest.VoucherGenerateRequestBuilder cut(String brokerId, BrokerCutType type,
      String value) {
    return planBase().cutBrokerId(brokerId).cutType(type).cutValue(value == null ? null : new BigDecimal(value));
  }

  @Test
  void theDiscountMessageSaysZeroIsFineOnlyWithACut() {
    BigDecimal minus = new BigDecimal("-1");
    assertThatThrownBy(() -> validator.validateGenerate(cut("b1", BrokerCutType.FLAT, "500").value(minus).build()))
        .hasMessage("Flat discount must be 0 or more");
    assertThatThrownBy(() -> validator.validateGenerate(
        cut("b1", BrokerCutType.FLAT, "500").type(VoucherType.PERCENT_OFF).value(minus).build()))
        .hasMessage("Percent off must be 0 or more and at most 100");
    assertThatThrownBy(() -> validator.validateGenerate(planBase().value(minus).build()))
        .hasMessage("Flat discount must be greater than 0");
  }
}
