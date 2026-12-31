package com.inventory.plan.service.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.repository.AddOnRepository;
import com.inventory.plan.domain.repository.AddOnVoucherRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.mapper.VoucherMapper;
import com.inventory.plan.mapper.VoucherMapperImpl;
import com.inventory.plan.rest.dto.request.PlanVoucherPreviewRequest;
import com.inventory.plan.rest.dto.request.VoucherGenerateRequest;
import com.inventory.plan.rest.dto.response.AdminVoucherResponse;
import com.inventory.plan.rest.dto.response.PlanVoucherPreviewResponse;
import com.inventory.plan.validation.VoucherAdminValidator;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class VoucherAdminServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");
  private static final String BELOW_BASE =
      "₹4,000 off takes Starter to ₹3,999, below its base price ₹4,999. Most you can give: ₹3,000 (37.50%).";

  private static final String CUT_TOO_BIG =
      "This cut takes Attendance below its base price ₹1,411. Most the broker can get: ₹499.16.";

  @Mock private AddOnVoucherRepository voucherRepository;
  @Mock private AddOnRepository addOnRepository;
  @Mock private PlanRepository planRepository;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private VoucherAdminValidator validator;
  @Mock private AuditService auditService;
  @Mock private BrokerDirectory brokerDirectory;
  @Spy private VoucherMapper voucherMapper = new VoucherMapperImpl();

  @InjectMocks
  private VoucherAdminService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void generatesPlanVoucherWithPlanPrefixAndAudit() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999", "4999")));
    echoInserts();

    List<AdminVoucherResponse> created = service.generate(planRequest("STARTER", "1000", 2), "admin-1");

    assertThat(created).hasSize(2);
    assertThat(created).allSatisfy(v -> {
      assertThat(v.getTarget()).isEqualTo(VoucherTarget.PLAN);
      assertThat(v.getPlanCode()).isEqualTo("STARTER");
      assertThat(v.getPlanName()).isEqualTo("Starter");
      assertThat(v.getAddOnCode()).isNull();
      assertThat(v.getCode()).startsWith("STA-");
    });
    Map<String, Object> after = auditAfter();
    assertThat(after).containsEntry("target", VoucherTarget.PLAN).containsEntry("planCode", "STARTER");
    assertThat(after).doesNotContainKey("addOnCode");
  }

  @Test
  void rejectsPlanVoucherBelowBase() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999", "4999")));

    assertThatThrownBy(() -> service.generate(planRequest("STARTER", "4000", 1), "admin-1"))
        .isInstanceOf(ValidationException.class)
        .hasMessage(BELOW_BASE);
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void rejectsUnknownOrHiddenOrUnsoldPlan() {
    when(planRepository.findByCode("NOPE")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.generate(planRequest("NOPE", "1000", 1), "admin-1"))
        .isInstanceOf(ResourceNotFoundException.class);

    Plan hidden = starter("7999", "4999");
    hidden.setCode("HIDDEN");
    hidden.setActive(false);
    when(planRepository.findByCode("HIDDEN")).thenReturn(Optional.of(hidden));
    assertThatThrownBy(() -> service.generate(planRequest("HIDDEN", "1000", 1), "admin-1"))
        .isInstanceOf(ValidationException.class);

    Plan unsold = starter("7999", "4999");
    unsold.setCode("UNSOLD");
    unsold.setArcPrice(null);
    unsold.setPrice(null);
    when(planRepository.findByCode("UNSOLD")).thenReturn(Optional.of(unsold));
    assertThatThrownBy(() -> service.generate(planRequest("UNSOLD", "1000", 1), "admin-1"))
        .isInstanceOf(ValidationException.class);

    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void addOnVoucherGenerationUnchanged() {
    AddOn addOn = new AddOn();
    addOn.setCode("EXTRA_SMS");
    addOn.setActive(true);
    when(addOnRepository.findByCode("EXTRA_SMS")).thenReturn(Optional.of(addOn));
    echoInserts();
    VoucherGenerateRequest request = VoucherGenerateRequest.builder()
        .addOnCode("extra_sms").type(VoucherType.PERCENT_OFF).value(new BigDecimal("10")).count(1).build();

    List<AdminVoucherResponse> created = service.generate(request, "admin-1");

    assertThat(created.get(0).getAddOnCode()).isEqualTo("EXTRA_SMS");
    assertThat(created.get(0).getTarget()).isEqualTo(VoucherTarget.ADD_ON);
    assertThat(created.get(0).getPlanCode()).isNull();
    assertThat(created.get(0).getCode()).startsWith("EXT-");
    Map<String, Object> after = auditAfter();
    assertThat(after).containsEntry("addOnCode", "EXTRA_SMS").doesNotContainKey("planCode").doesNotContainKey("target");
    assertThat(after.keySet()).containsExactly("addOnCode", "type", "value", "count", "maxRedemptions",
        "singleUsePerShop", "issuedToShopId", "validFrom", "validTo", "codes");
  }

  @Test
  void previewReturnsFiguresAndMessage() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999", "4999")));

    PlanVoucherPreviewResponse over = service.previewPlan(preview("4000"));
    assertThat(over.isAllowed()).isFalse();
    assertThat(over.getMaxFlat()).isEqualByComparingTo("3000.00");
    assertThat(over.getMaxPercent()).isEqualByComparingTo("37.50");
    assertThat(over.getMessage()).isEqualTo(BELOW_BASE);
    assertThat(over.getPlanCode()).isEqualTo("STARTER");
    assertThat(over.getPlanName()).isEqualTo("Starter");

    PlanVoucherPreviewResponse ok = service.previewPlan(preview("1000"));
    assertThat(ok.isAllowed()).isTrue();
    assertThat(ok.getPriceAfter()).isEqualByComparingTo("6999.00");
    assertThat(ok.getMessage()).isNull();
  }

  @Test
  void previewOfUnknownOrInactiveOrUnsoldPlanFailsLikeGenerate() {
    when(planRepository.findByCode("NOPE")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.previewPlan(previewOf("nope"))).isInstanceOf(ResourceNotFoundException.class);

    Plan hidden = starter("7999", "4999");
    hidden.setActive(false);
    when(planRepository.findByCode("HIDDEN")).thenReturn(Optional.of(hidden));
    assertThatThrownBy(() -> service.previewPlan(previewOf("HIDDEN"))).isInstanceOf(ValidationException.class);

    Plan unsold = starter("7999", "4999");
    unsold.setArcPrice(null);
    unsold.setPrice(null);
    when(planRepository.findByCode("UNSOLD")).thenReturn(Optional.of(unsold));
    assertThatThrownBy(() -> service.previewPlan(previewOf("UNSOLD"))).isInstanceOf(ValidationException.class);
  }

  @Test
  void previewRunsTheShapeValidatorFirst() {
    PlanVoucherPreviewRequest request = preview("0");
    Mockito.doThrow(new ValidationException("Flat discount must be greater than 0"))
        .when(validator).validatePlanPreview(request);

    assertThatThrownBy(() -> service.previewPlan(request)).isInstanceOf(ValidationException.class);
    verify(planRepository, never()).findByCode(any());
  }

  private static PlanVoucherPreviewRequest previewOf(String planCode) {
    PlanVoucherPreviewRequest request = preview("1000");
    request.setPlanCode(planCode);
    return request;
  }

  @Test
  void listFiltersByPlanCode() {
    AddOnVoucher voucher = AddOnVoucher.builder().code("STA-1").target(VoucherTarget.PLAN).planCode("STARTER").build();
    when(voucherRepository.findByPlanCode(eq("STARTER"), any(Pageable.class))).thenReturn(List.of(voucher));
    when(planRepository.findByCodeIn(any())).thenReturn(List.of(starter("7999", "4999")));

    List<AdminVoucherResponse> result = service.list(null, " starter ", null, null, null);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).getPlanName()).isEqualTo("Starter");
    verify(voucherRepository, never()).findAll(any(Pageable.class));
  }

  @Test
  void listByAddOnTargetIncludesLegacyNullTargetVouchers() {
    AddOnVoucher legacy = AddOnVoucher.builder().code("OLD-1").addOnCode("EXTRA_SMS").build();
    when(voucherRepository.findAddOnTargeted(any(Pageable.class))).thenReturn(List.of(legacy));

    List<AdminVoucherResponse> result = service.list(null, null, VoucherTarget.ADD_ON, null, null);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).getTarget()).isEqualTo(VoucherTarget.ADD_ON);
  }

  @Test
  void listByPlanTargetAndNoFilter() {
    when(voucherRepository.findByTarget(eq(VoucherTarget.PLAN), any(Pageable.class))).thenReturn(List.of());
    when(voucherRepository.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

    assertThat(service.list(null, null, VoucherTarget.PLAN, null, null)).isEmpty();
    assertThat(service.list(null, null, null, null, null)).isEmpty();
  }

  @Test
  void listToleratesLegacyPlansWithoutCode() {
    Plan legacyA = new Plan();
    legacyA.setPlanName("Old A");
    Plan legacyB = new Plan();
    legacyB.setPlanName("Old B");
    when(planRepository.findByCodeIn(any())).thenReturn(List.of(legacyA, legacyB, starter("7999", "4999")));
    AddOnVoucher voucher = AddOnVoucher.builder().code("STA-1").target(VoucherTarget.PLAN).planCode("STARTER").build();
    when(voucherRepository.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(voucher)));

    assertThat(service.list(null, null, null, null, null).get(0).getPlanName()).isEqualTo("Starter");
  }

  @Test
  void theListLooksUpOnlyThePlansItsVouchersName() {
    AddOnVoucher planVoucher = AddOnVoucher.builder().code("STA-1").target(VoucherTarget.PLAN).planCode("STARTER").build();
    AddOnVoucher addOnVoucher = AddOnVoucher.builder().code("EXT-1").addOnCode("EXTRA_SMS").build();
    when(voucherRepository.findAll(any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of(planVoucher, addOnVoucher)));
    when(planRepository.findByCodeIn(Set.of("STARTER"))).thenReturn(List.of(starter("7999", "4999")));

    assertThat(service.list(null, null, null, null, null).get(0).getPlanName()).isEqualTo("Starter");
    verify(planRepository, never()).findAll();
  }

  @Test
  void anAddOnOnlyPageLooksUpNoPlans() {
    when(voucherRepository.findAddOnTargeted(any(Pageable.class)))
        .thenReturn(List.of(AddOnVoucher.builder().code("EXT-1").addOnCode("EXTRA_SMS").build()));

    service.list(null, null, VoucherTarget.ADD_ON, null, null);

    Mockito.verifyNoInteractions(planRepository);
  }

  private void echoInserts() {
    when(mongoTemplate.insert(any(AddOnVoucher.class))).thenAnswer(inv -> {
      AddOnVoucher v = inv.getArgument(0);
      AddOnVoucher copy = AddOnVoucher.builder().build();
      BeanUtils.copyProperties(v, copy);
      copy.setId("id-" + v.getCode());
      return copy;
    });
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> auditAfter() {
    ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(captor.capture());
    return (Map<String, Object>) captor.getValue().getAfter();
  }

  private static VoucherGenerateRequest planRequest(String planCode, String flat, int count) {
    return VoucherGenerateRequest.builder()
        .target(VoucherTarget.PLAN).planCode(planCode).type(VoucherType.FLAT_OFF)
        .value(new BigDecimal(flat)).count(count).build();
  }

  private static PlanVoucherPreviewRequest preview(String flat) {
    return PlanVoucherPreviewRequest.builder().planCode("STARTER").type(VoucherType.FLAT_OFF)
        .value(new BigDecimal(flat)).build();
  }

  private static Plan starter(String arcPrice, String basePrice) {
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setPlanName("Starter");
    plan.setArcPrice(new BigDecimal(arcPrice));
    plan.setBasePrice(new BigDecimal(basePrice));
    return plan;
  }

  @Test
  void anHrVoucherStoresTheCutAndLeavesTheMadeByBrokerEmpty() {
    hrPlan("1410");
    broker(BrokerStatus.APPROVED);
    echoInserts();

    AdminVoucherResponse created = service.generate(cutRequest("0", "500"), "admin-1").get(0);

    ArgumentCaptor<AddOnVoucher> saved = ArgumentCaptor.forClass(AddOnVoucher.class);
    verify(mongoTemplate).insert(saved.capture());
    assertThat(saved.getValue().getBrokerId()).isNull();
    assertThat(saved.getValue().getCutBrokerId()).isEqualTo("b1");
    assertThat(saved.getValue().getCutType()).isEqualTo(BrokerCutType.FLAT);
    assertThat(saved.getValue().getCutValue()).isEqualByComparingTo("500");
    assertThat(created.getCutBrokerId()).isEqualTo("b1");
    assertThat(created.getCutBrokerName()).isEqualTo("Broker One");
    assertThat(auditAfter()).containsEntry("cutBrokerId", "b1").containsEntry("cutType", BrokerCutType.FLAT)
        .containsEntry("cutValue", new BigDecimal("500"));
  }

  @Test
  void aCutAboveTheMostAllowedIsRefusedNamingIt() {
    hrPlan("1411");
    broker(BrokerStatus.APPROVED);

    assertThatThrownBy(() -> service.generate(cutRequest("0", "500"), "admin-1"))
        .isInstanceOf(ValidationException.class).hasMessage(CUT_TOO_BIG);
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void theDiscountLeavesLessRoomForTheCut() {
    hrPlan("1410");
    broker(BrokerStatus.APPROVED);

    // 1900 after the voucher: 1610.17 - 1194.92 without GST
    assertThatThrownBy(() -> service.generate(cutRequest("100", "500"), "admin-1"))
        .hasMessageContaining("₹415.25");
  }

  @Test
  void onlyAnApprovedBrokerCanBeNamedForACut() {
    hrPlan("1410");
    for (BrokerStatus status : List.of(BrokerStatus.PENDING, BrokerStatus.SUSPENDED, BrokerStatus.REJECTED)) {
      broker(status);
      assertThatThrownBy(() -> service.generate(cutRequest("0", "500"), "admin-1"))
          .isInstanceOf(ValidationException.class).hasMessageContaining("approved");
    }
    when(brokerDirectory.find("b1")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.generate(cutRequest("0", "500"), "admin-1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("approved");
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void aCutChecksThePlanItIsFor() {
    Plan plan = hrPlan("1410");
    Mockito.doThrow(new ValidationException("not an HR plan")).when(validator)
        .validateCutPlan(plan, BrokerCutType.FLAT, new BigDecimal("500"));

    assertThatThrownBy(() -> service.generate(cutRequest("0", "500"), "admin-1")).hasMessage("not an HR plan");
    assertThatThrownBy(() -> service.previewPlan(cutPreview("500"))).hasMessage("not an HR plan");
  }

  @Test
  void thePreviewShowsTheCutAndTheMostAllowed() {
    hrPlan("1411");
    broker(BrokerStatus.APPROVED);

    PlanVoucherPreviewResponse over = service.previewPlan(cutPreview("500"));
    assertThat(over.getCutAmount()).isEqualTo("499.16");
    assertThat(over.getCutMax()).isEqualTo("499.16");
    assertThat(over.getCutAllowed()).isFalse();
    assertThat(over.getCutMessage()).isEqualTo(CUT_TOO_BIG);
    assertThat(over.isAllowed()).isTrue();

    PlanVoucherPreviewResponse ok = service.previewPlan(cutPreview("300"));
    assertThat(ok.getCutAmount()).isEqualTo("300.00");
    assertThat(ok.getCutAllowed()).isTrue();
    assertThat(ok.getCutMessage()).isNull();
  }

  @Test
  void aPreviewWithoutACutHasNoCutFigures() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999", "4999")));

    PlanVoucherPreviewResponse response = service.previewPlan(preview("1000"));

    assertThat(response.getCutAmount()).isNull();
    assertThat(response.getCutMax()).isNull();
    assertThat(response.getCutAllowed()).isNull();
    Mockito.verifyNoInteractions(brokerDirectory);
  }

  @Test
  void theListNamesTheCutBrokersInOneRead() {
    AddOnVoucher first = AddOnVoucher.builder().code("HR-1").cutBrokerId("b1").build();
    AddOnVoucher second = AddOnVoucher.builder().code("HR-2").cutBrokerId("b1").build();
    AddOnVoucher plain = AddOnVoucher.builder().code("EXT-1").build();
    when(voucherRepository.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(first, second, plain)));
    when(brokerDirectory.namesOf(Set.of("b1"))).thenReturn(Map.of("b1", "Broker One"));

    assertThat(service.list(null, null, null, null, null)).extracting(AdminVoucherResponse::getCutBrokerName)
        .containsExactly("Broker One", "Broker One", null);
    verify(brokerDirectory).namesOf(any());
  }

  private Plan hrPlan(String basePrice) {
    Plan plan = starter("2000", basePrice);
    plan.setCode("HR_ATTENDANCE");
    plan.setPlanName("Attendance");
    plan.setVerticalId("hr");
    when(planRepository.findByCode("HR_ATTENDANCE")).thenReturn(Optional.of(plan));
    return plan;
  }

  private void broker(BrokerStatus status) {
    when(brokerDirectory.find("b1"))
        .thenReturn(Optional.of(new BrokerInfo("b1", status, "Broker One", null, List.of())));
  }

  private static VoucherGenerateRequest cutRequest(String flatOff, String flatCut) {
    VoucherGenerateRequest request = planRequest("HR_ATTENDANCE", flatOff, 1);
    request.setCutBrokerId(" b1 ");
    request.setCutType(BrokerCutType.FLAT);
    request.setCutValue(new BigDecimal(flatCut));
    return request;
  }

  private static PlanVoucherPreviewRequest cutPreview(String flatCut) {
    return PlanVoucherPreviewRequest.builder().planCode("HR_ATTENDANCE").type(VoucherType.FLAT_OFF)
        .value(BigDecimal.ZERO).cutBrokerId("b1").cutType(BrokerCutType.FLAT)
        .cutValue(new BigDecimal(flatCut)).build();
  }

  @Test
  void aCutThatRoundsToNothingIsRefusedAndShownAsNotAllowed() {
    hrPlan("1410");
    broker(BrokerStatus.APPROVED);
    VoucherGenerateRequest request = cutRequest("0", "0.0001");
    request.setCutType(BrokerCutType.PERCENT);
    PlanVoucherPreviewRequest preview = cutPreview("0.0001");
    preview.setCutType(BrokerCutType.PERCENT);

    assertThatThrownBy(() -> service.generate(request, "admin-1")).isInstanceOf(ValidationException.class)
        .hasMessage("This cut comes to less than one paisa, so the broker would get nothing");
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
    PlanVoucherPreviewResponse shown = service.previewPlan(preview);
    assertThat(shown.getCutAllowed()).isFalse();
    assertThat(shown.getCutMessage())
        .isEqualTo("This cut comes to less than one paisa, so the broker would get nothing");
  }
}
