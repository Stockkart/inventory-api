package com.inventory.plan.service.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.BrokerCutType;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.repository.AddOnVoucherRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.request.BrokerVoucherCreateRequest;
import com.inventory.plan.rest.dto.request.PlanVoucherPreviewRequest;
import com.inventory.plan.rest.dto.response.BrokerVoucherPreviewResponse;
import com.inventory.plan.rest.dto.response.BrokerVoucherResponse;
import com.inventory.plan.validation.VoucherAdminValidator;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import com.mongodb.client.result.UpdateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerVoucherServiceTest {

  @Mock private BrokerDirectory brokerDirectory;
  @Mock private BrokerRulesApi brokerRulesApi;
  @Mock private PlanRepository planRepository;
  @Mock private AddOnVoucherRepository voucherRepository;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private AuditService auditService;
  @Spy private VoucherAdminValidator validator = new VoucherAdminValidator();
  @InjectMocks private BrokerVoucherService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(Instant.parse("2026-12-09T06:00:00Z"), ZoneOffset.UTC);
    approved("b1");
    // list price 7000, base 5000 -> room 2000; a 20% right is 20% of that room = 400
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setPlanName("Starter");
    plan.setPrice(new BigDecimal("7000.00"));
    plan.setBasePrice(new BigDecimal("5000.00"));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan));
    when(brokerRulesApi.effectiveSellRights("b1")).thenReturn(List.of(new SellRight("STARTER", new BigDecimal("20.00"))));
    when(mongoTemplate.insert(any(AddOnVoucher.class))).thenAnswer(i -> i.getArgument(0));
  }

  private void approved(String id) {
    when(brokerDirectory.find(id)).thenReturn(Optional.of(
        new BrokerInfo(id, BrokerStatus.APPROVED, "B", null, List.of())));
  }

  private static BrokerVoucherCreateRequest req(VoucherType type, String value) {
    return BrokerVoucherCreateRequest.builder().planCode("starter").type(type).value(new BigDecimal(value)).build();
  }

  @Test
  void createsWithinTheRightWithBrokerAndSingleUse() {
    BrokerVoucherResponse r = service.create("b1", req(VoucherType.PERCENT_OFF, "5"));
    ArgumentCaptor<AddOnVoucher> saved = ArgumentCaptor.forClass(AddOnVoucher.class);
    verify(mongoTemplate).insert(saved.capture());
    AddOnVoucher v = saved.getValue();
    assertThat(v.getBrokerId()).isEqualTo("b1");
    assertThat(v.isSingleUsePerShop()).isTrue();
    assertThat(v.getTarget()).isEqualTo(VoucherTarget.PLAN);
    assertThat(v.getPlanCode()).isEqualTo("STARTER");
    assertThat(v.getCreatedByUserId()).isEqualTo("broker:b1");
    assertThat(v.getCode()).startsWith("STA-");
    assertThat(r.getCode()).isEqualTo(v.getCode());
  }

  @Test
  void onePaisaAboveTheMaxFails() {
    // a 20% right on a 2000 room = 400.00; flat 400.01 is one paisa over
    assertThatThrownBy(() -> service.create("b1", req(VoucherType.FLAT_OFF, "400.01")))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Most you can give on Starter is ₹400");
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void flatAmountExactlyAtTheMaxPasses() {
    service.create("b1", req(VoucherType.FLAT_OFF, "400.00"));
    verify(mongoTemplate).insert(any(AddOnVoucher.class));
  }

  @Test
  void planOutsideRightsFails() {
    when(brokerRulesApi.effectiveSellRights("b1")).thenReturn(List.of());
    assertThatThrownBy(() -> service.create("b1", req(VoucherType.PERCENT_OFF, "1")))
        .hasMessage("You cannot sell STARTER");
  }

  @Test
  void pendingAndSuspendedBrokersCannotCreate() {
    for (BrokerStatus status : List.of(BrokerStatus.PENDING, BrokerStatus.SUSPENDED)) {
      when(brokerDirectory.find("b2")).thenReturn(Optional.of(new BrokerInfo("b2", status, "B", null, List.of())));
      assertThatThrownBy(() -> service.create("b2", req(VoucherType.PERCENT_OFF, "1")))
          .hasMessage("Only approved brokers can create vouchers");
    }
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
  }

  @Test
  void aFullRightStillStopsAtTheBasePrice() {
    when(brokerRulesApi.effectiveSellRights("b1")).thenReturn(List.of(new SellRight("STARTER", new BigDecimal("100.00"))));
    assertThatThrownBy(() -> service.create("b1", req(VoucherType.PERCENT_OFF, "40")))
        .hasMessage("Most you can give on Starter is ₹2,000");
  }

  @Test
  void setActiveOnAnotherBrokersVoucherFails() {
    when(voucherRepository.findById("v1")).thenReturn(Optional.of(AddOnVoucher.builder().id("v1").brokerId("other").build()));
    assertThatThrownBy(() -> service.setActive("b1", "v1", false)).isInstanceOf(ResourceNotFoundException.class);
    verify(mongoTemplate, never()).updateFirst(any(), any(), any(Class.class));
  }

  @Test
  void aBrokerCannotTurnBackOnAVoucherAnAdminTurnedOff() {
    when(voucherRepository.findById("v1")).thenReturn(Optional.of(
        AddOnVoucher.builder().id("v1").code("STA-1").brokerId("b1").active(false).deactivatedByType("ADMIN").build()));
    assertThatThrownBy(() -> service.setActive("b1", "v1", true)).isInstanceOf(ValidationException.class)
        .hasMessageContaining("admin");
    verify(mongoTemplate, never()).updateFirst(any(), any(), any(Class.class));
  }

  @Test
  void aBrokerDeactivationIsStampedAndCanBeUndone() {
    when(voucherRepository.findById("v1")).thenReturn(Optional.of(
        AddOnVoucher.builder().id("v1").code("STA-1").brokerId("b1").active(true).build()));
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AddOnVoucher.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    service.setActive("b1", "v1", false);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateFirst(any(Query.class), update.capture(), eq(AddOnVoucher.class));
    assertThat(update.getValue().getUpdateObject().get("$set").toString())
        .contains("deactivatedByType=BROKER").contains("deactivatedById=b1");
  }

  @Test
  void onlyAnApprovedBrokerCanChangeActive() {
    when(brokerDirectory.find("b2")).thenReturn(Optional.of(
        new BrokerInfo("b2", BrokerStatus.SUSPENDED, "B", null, List.of())));
    assertThatThrownBy(() -> service.setActive("b2", "v1", true)).isInstanceOf(ValidationException.class);
    verify(mongoTemplate, never()).updateFirst(any(), any(), any(Class.class));
  }

  @Test
  void listReturnsOnlyOwnVouchers() {
    when(voucherRepository.findByBrokerIdOrderByCreatedAtDesc("b1")).thenReturn(List.of(
        AddOnVoucher.builder().id("v1").code("STA-1").brokerId("b1").planCode("STARTER").build()));
    assertThat(service.list("b1")).extracting(BrokerVoucherResponse::getCode).containsExactly("STA-1");
  }

  @Test
  void previewReportsOutOfRightsInsteadOfThrowing() {
    BrokerVoucherPreviewResponse p = service.preview("b1",
        PlanVoucherPreviewRequest.builder().planCode("STARTER").type(VoucherType.PERCENT_OFF)
            .value(new BigDecimal("25")).build());
    assertThat(p.isWithinRights()).isFalse();
    assertThat(p.getMessage()).contains("₹400");
    assertThat(p.getMaxDiscountPercent()).isEqualByComparingTo("20");
    assertThat(p.getDiscount()).isEqualByComparingTo("1750");
    BrokerVoucherPreviewResponse ok = service.preview("b1",
        PlanVoucherPreviewRequest.builder().planCode("STARTER").type(VoucherType.PERCENT_OFF)
            .value(new BigDecimal("5")).build());
    assertThat(ok.isWithinRights()).isTrue();
    assertThat(ok.getMessage()).isNull();
    assertThat(ok.getPriceAfter()).isEqualByComparingTo("6650");
  }

  @Test
  void aBrokerCannotMakeAVoucherForAnHrPlanEvenWithARight() {
    Plan hr = new Plan();
    hr.setCode("STARTER");
    hr.setPlanName("Attendance");
    hr.setVerticalId("hr");
    hr.setPrice(new BigDecimal("7000.00"));
    hr.setBasePrice(new BigDecimal("5000.00"));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(hr));

    assertThatThrownBy(() -> service.create("b1", req(VoucherType.PERCENT_OFF, "1")))
        .isInstanceOf(ValidationException.class).hasMessage("Only an admin can make vouchers for an HR plan");
    verify(mongoTemplate, never()).insert(any(AddOnVoucher.class));
    assertThat(service.preview("b1", PlanVoucherPreviewRequest.builder().planCode("STARTER")
        .type(VoucherType.PERCENT_OFF).value(BigDecimal.ONE).build()).isWithinRights()).isFalse();
  }

  @Test
  void aBrokerCannotMakeAZeroDiscountVoucher() {
    assertThatThrownBy(() -> service.create("b1", req(VoucherType.FLAT_OFF, "0")))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void aBrokersPreviewIgnoresTheAdminOnlyCutFields() {
    PlanVoucherPreviewRequest request = PlanVoucherPreviewRequest.builder().planCode("STARTER")
        .type(VoucherType.FLAT_OFF).value(BigDecimal.ZERO)
        .cutBrokerId("b1").cutType(BrokerCutType.FLAT).cutValue(BigDecimal.TEN).build();
    // a 0 discount is valid only with a cut, so the cut must not be seen
    assertThatThrownBy(() -> service.preview("b1", request)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.preview("b1", null)).isInstanceOf(ValidationException.class);
  }
}
