package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.PaidTerm;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.domain.repository.AddOnRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.mapper.AddOnMapper;
import com.inventory.plan.rest.dto.request.AddOnAdminRequest;
import com.inventory.plan.rest.dto.request.AddOnGrantRequest;
import com.inventory.plan.validation.AddOnAdminValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class AddOnAdminServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-01T10:00:00Z");
  private static final Instant TERM_END = Instant.parse("2026-10-01T10:00:00Z");

  @Mock private AddOnRepository addOnRepository;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private AddOnMapper addOnMapper;
  @Mock private PlanRepository planRepository;
  @org.mockito.Spy private AddOnAdminValidator validator = new AddOnAdminValidator();
  @Mock private AuditService auditService;
  @Mock private EntitlementService entitlementService;
  @Mock private ShopAddOnService shopAddOnService;
  @Mock private AddOnCatalogueService addOnCatalogueService;

  @Mock private ShopPort shopProvider;

  @InjectMocks
  private AddOnAdminService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void manualGrantOfAnAnnualAddOnEndsWithTheShopsCurrentTermAndIsAudited() {
    AddOn marketing = feature();
    when(addOnRepository.findByCode("MARKETING_MODULE")).thenReturn(Optional.of(marketing));
    when(entitlementService.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", null, null,
        EntitlementSource.TRIAL, Set.of(), 2, 100, TERM_END, Set.of(), null, null));
    ShopAddOn granted = ShopAddOn.builder().id("g-1").shopId("shop-1").addOnCode("MARKETING_MODULE").quantity(1).build();
    when(shopAddOnService.grantByAdmin("shop-1", marketing, 1, TERM_END, "admin-1", "goodwill")).thenReturn(granted);

    service.grant(request("marketing_module"), "admin-1");

    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("ADD_ON_GRANTED");
    assertThat(audit.getValue().getReason()).isEqualTo("goodwill");
    assertThat(audit.getValue().getTargetId()).isEqualTo("g-1");
  }

  @Test
  void manualGrantWithoutATermNeedsAnExplicitExpiry() {
    when(addOnRepository.findByCode("MARKETING_MODULE")).thenReturn(Optional.of(feature()));
    when(entitlementService.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", null, null,
        EntitlementSource.TRIAL, Set.of(), 2, 100, NOW.minusSeconds(1), Set.of(), null, null));

    assertThatThrownBy(() -> service.grant(request("MARKETING_MODULE"), "admin-1"))
        .isInstanceOf(ValidationException.class);
    verify(shopAddOnService, never()).grantByAdmin(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void creditsNeverExpire() {
    AddOn credits = AddOn.builder().id("a-2").code("OCR_TOPUP_500").billingType(AddOnBillingType.ONE_TIME)
        .grantType(AddOnGrantType.OCR_CREDITS).grantsQuantity(500).build();
    when(addOnRepository.findByCode("OCR_TOPUP_500")).thenReturn(Optional.of(credits));
    when(shopAddOnService.grantByAdmin(eq("shop-1"), eq(credits), eq(1), eq(null), eq("admin-1"), eq("goodwill")))
        .thenReturn(ShopAddOn.builder().id("g-2").shopId("shop-1").build());

    service.grant(request("OCR_TOPUP_500"), "admin-1");

    verify(entitlementService, never()).resolve(any());
  }

  @Test
  void aStaffAddOnMustNameAnExistingHrPlan() {
    AddOnAdminRequest request = AddOnAdminRequest.builder().code("HR_EXTRA_STAFF").name("Extra staff")
        .price(new BigDecimal("100")).grantType(AddOnGrantType.STAFF).grantsQuantity(1)
        .verticalId("hr").planCode("GROWTH").build();
    when(planRepository.findByCode("GROWTH")).thenReturn(Optional.empty(), Optional.of(new Plan()));

    assertThatThrownBy(() -> service.create(request, "admin-1")).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.create(request, "admin-1")).isInstanceOf(ValidationException.class);
    verify(mongoTemplate, never()).insert(any(AddOn.class));
  }

  @Test
  void createStoresAStaffAddOnWithItsHrPlan() {
    Plan hr = new Plan();
    hr.setVerticalId("hr");
    when(planRepository.findByCode("HR_ATTENDANCE")).thenReturn(Optional.of(hr));
    AddOnAdminRequest request = AddOnAdminRequest.builder().code("HR_EXTRA_STAFF").name("Extra staff")
        .price(new BigDecimal("100")).grantType(AddOnGrantType.STAFF).grantsQuantity(1)
        .verticalId("HR").planCode("HR_ATTENDANCE").build();
    when(addOnMapper.toEntity(request)).thenReturn(staff("HR", "HR_ATTENDANCE"));
    when(mongoTemplate.insert(any(AddOn.class))).thenAnswer(inv -> inv.getArgument(0));

    service.create(request, "admin-1");

    ArgumentCaptor<AddOn> inserted = ArgumentCaptor.forClass(AddOn.class);
    verify(mongoTemplate).insert(inserted.capture());
    assertThat(inserted.getValue().getVerticalId()).isEqualTo("hr");
    assertThat(inserted.getValue().getPlanCode()).isEqualTo("HR_ATTENDANCE");
  }

  @Test
  void updateThatOmitsTheScopeKeepsTheStoredBusinessTypeAndPlan() {
    AddOn stored = staff("hr", "HR_ATTENDANCE");
    when(addOnRepository.findById("a-3")).thenReturn(Optional.of(stored));
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(AddOn.class))).thenReturn(stored);
    AddOnAdminRequest request = AddOnAdminRequest.builder().name("Extra staff")
        .price(new BigDecimal("120")).grantsQuantity(1).build();

    service.update("a-3", request, "admin-1");

    assertThat(request.getVerticalId()).isEqualTo("hr");
    assertThat(request.getPlanCode()).isEqualTo("HR_ATTENDANCE");
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).findAndModify(any(Query.class), update.capture(), any(FindAndModifyOptions.class),
        eq(AddOn.class));
    // neither is written, so the stored values stay
    assertThat(update.getValue().getUpdateObject().toString()).doesNotContain("verticalId", "planCode");
  }

  @Test
  void adminCannotGrantAPlanOrAddOnOfAnotherBusinessType() {
    when(addOnRepository.findByCode("MARKETING_MODULE")).thenReturn(Optional.of(feature()));
    when(shopProvider.getShop("shop-1"))
        .thenReturn(Optional.of(new ShopPort.ShopInfo("shop-1", null, null, "hr")));

    assertThatThrownBy(() -> service.grant(request("MARKETING_MODULE"), "admin-1"))
        .isInstanceOf(ValidationException.class);
    verify(shopAddOnService, never()).grantByAdmin(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void extraStaffForAPlanTheShopIsNotOnAreRefused() {
    onHrPlan("HR_SALARY");
    assertThatThrownBy(() -> service.grant(request("HR_EXTRA_STAFF"), "admin-1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("HR_ATTENDANCE");

    // on trial, or after the plan ended
    when(entitlementService.paidTerm("shop-1")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.grant(request("HR_EXTRA_STAFF"), "admin-1"))
        .isInstanceOf(ValidationException.class);
    verify(shopAddOnService, never()).grantByAdmin(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void extraStaffForTheShopsCurrentPlanAreGranted() {
    onHrPlan("HR_ATTENDANCE");
    when(entitlementService.resolve("shop-1")).thenReturn(new ShopEntitlements("shop-1", "plan-1", "HR_ATTENDANCE",
        EntitlementSource.PLAN, Set.of(), null, null, TERM_END, Set.of(), "hr", 3));
    when(shopAddOnService.grantByAdmin(eq("shop-1"), any(), eq(1), eq(TERM_END), eq("admin-1"), eq("goodwill")))
        .thenReturn(ShopAddOn.builder().id("g-3").shopId("shop-1").build());

    service.grant(request("HR_EXTRA_STAFF"), "admin-1");

    verify(auditService).record(any());
  }

  private void onHrPlan(String planCode) {
    when(addOnRepository.findByCode("HR_EXTRA_STAFF")).thenReturn(Optional.of(staff("hr", "HR_ATTENDANCE")));
    when(shopProvider.getShop("shop-1"))
        .thenReturn(Optional.of(new ShopPort.ShopInfo("shop-1", "plan-1", TERM_END, "hr")));
    when(entitlementService.paidTerm("shop-1")).thenReturn(Optional.of(new PaidTerm("plan-1", TERM_END)));
    Plan plan = new Plan();
    plan.setCode(planCode);
    when(planRepository.findById("plan-1")).thenReturn(Optional.of(plan));
  }

  private static AddOn staff(String verticalId, String planCode) {
    return AddOn.builder().id("a-3").code("HR_EXTRA_STAFF").billingType(AddOnBillingType.ANNUAL)
        .grantType(AddOnGrantType.STAFF).grantsQuantity(1).verticalId(verticalId).planCode(planCode).build();
  }

  private static AddOnGrantRequest request(String code) {
    return AddOnGrantRequest.builder().shopId("shop-1").addOnCode(code).reason("goodwill").build();
  }

  private static AddOn feature() {
    return AddOn.builder().id("a-1").code("MARKETING_MODULE").billingType(AddOnBillingType.ANNUAL)
        .grantType(AddOnGrantType.FEATURE).grantsFeature(PlanFeature.MARKETING).grantsQuantity(1).build();
  }
}
