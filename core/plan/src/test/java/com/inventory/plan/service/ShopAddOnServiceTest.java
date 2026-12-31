package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopAddOnSource;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.mapper.AddOnMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ShopAddOnServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-01T10:00:00Z");
  private static final Instant TERM_END = Instant.parse("2027-09-01T10:00:00Z");

  @Mock private ShopAddOnRepository shopAddOnRepository;
  @Mock private AddOnCatalogueService catalogue;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private EntitlementService entitlementService;
  @Mock private AddOnMapper addOnMapper;

  @Mock private StaffCountPort staffCount;
  @Mock private PlanTransactionRepository planTransactionRepository;

  @InjectMocks
  private StaffCoverage staffCoverage;

  @InjectMocks
  private ShopAddOnService service;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(service, "staffCoverage", staffCoverage);
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void grantsEachAddOnLineWithTheRightExpiryAndCredits() {
    when(catalogue.byCode(anyCollection())).thenReturn(Map.of(
        "MARKETING_MODULE", addOn("MARKETING_MODULE", AddOnBillingType.ANNUAL, AddOnGrantType.FEATURE, PlanFeature.MARKETING, 1),
        "ADDITIONAL_USER", addOn("ADDITIONAL_USER", AddOnBillingType.ANNUAL, AddOnGrantType.SEATS, null, 1),
        "OCR_TOPUP_500", addOn("OCR_TOPUP_500", AddOnBillingType.ONE_TIME, AddOnGrantType.OCR_CREDITS, null, 500)));

    service.grantForOrder(order(), TERM_END);

    ArgumentCaptor<ShopAddOn> grants = ArgumentCaptor.forClass(ShopAddOn.class);
    verify(mongoTemplate, times(3)).insert(grants.capture());
    assertThat(grants.getAllValues()).allSatisfy(grant -> {
      assertThat(grant.getSourceOrderId()).isEqualTo("order-1");
      assertThat(grant.getSource()).isEqualTo(ShopAddOnSource.ORDER);
    });
    ShopAddOn feature = grants.getAllValues().get(0);
    assertThat(feature.getGrantsFeature()).isEqualTo(PlanFeature.MARKETING);
    assertThat(feature.getExpiresAt()).isEqualTo(TERM_END);
    ShopAddOn seats = grants.getAllValues().get(1);
    assertThat(seats.getGrantedQuantity()).isEqualTo(3);
    assertThat(seats.getRemainingCredits()).isNull();
    ShopAddOn credits = grants.getAllValues().get(2);
    assertThat(credits.getGrantedQuantity()).isEqualTo(1000);
    assertThat(credits.getRemainingCredits()).isEqualTo(1000);
    assertThat(credits.getExpiresAt()).isNull();
    verify(entitlementService).invalidate("shop-1");
  }

  @Test
  void repeatedGrantForTheSameOrderIsANoOp() {
    when(catalogue.byCode(anyCollection())).thenReturn(Map.of(
        "MARKETING_MODULE", addOn("MARKETING_MODULE", AddOnBillingType.ANNUAL, AddOnGrantType.FEATURE, PlanFeature.MARKETING, 1),
        "ADDITIONAL_USER", addOn("ADDITIONAL_USER", AddOnBillingType.ANNUAL, AddOnGrantType.SEATS, null, 1),
        "OCR_TOPUP_500", addOn("OCR_TOPUP_500", AddOnBillingType.ONE_TIME, AddOnGrantType.OCR_CREDITS, null, 500)));
    when(mongoTemplate.insert(any(ShopAddOn.class))).thenThrow(new DuplicateKeyException("dup"));

    service.grantForOrder(order(), TERM_END);

    verify(mongoTemplate, times(3)).insert(any(ShopAddOn.class));
  }

  @Test
  void aPricedLineGrantsWhatWasPaidForEvenIfTheCatalogueChanged() {
    PlanPaymentOrder order = order();
    OrderLine priced = OrderLine.builder().type("OCR_TOPUP").code("OCR_TOPUP_500").name("OCR 500").quantity(2)
        .grantType(AddOnGrantType.OCR_CREDITS).grantsQuantity(500).billingType(AddOnBillingType.ONE_TIME).build();
    order.setItems(List.of(priced));

    service.grantForOrder(order, TERM_END);

    ArgumentCaptor<ShopAddOn> grant = ArgumentCaptor.forClass(ShopAddOn.class);
    verify(mongoTemplate).insert(grant.capture());
    assertThat(grant.getValue().getGrantedQuantity()).isEqualTo(1000);
    assertThat(grant.getValue().getRemainingCredits()).isEqualTo(1000);
    verifyNoInteractions(catalogue);
  }

  @Test
  void planOnlyOrderGrantsNothing() {
    PlanPaymentOrder order = order();
    order.setItems(List.of(line("PLAN", "PROFESSIONAL", 1)));

    service.grantForOrder(order, TERM_END);

    verifyNoInteractions(mongoTemplate, catalogue, entitlementService);
  }

  @Test
  void consumesOneCreditConditionally() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
        eq(ShopAddOn.class))).thenReturn(new ShopAddOn(), (ShopAddOn) null);

    assertThat(service.consumeOcrCredit("shop-1")).isTrue();
    assertThat(service.consumeOcrCredit("shop-1")).isFalse();

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate, times(2)).findAndModify(query.capture(), any(Update.class),
        any(FindAndModifyOptions.class), eq(ShopAddOn.class));
    assertThat(query.getValue().getQueryObject().get("remainingCredits")).isEqualTo(new Document("$gte", 1));
    assertThat(query.getValue().getQueryObject().get("grantType")).isEqualTo(AddOnGrantType.OCR_CREDITS);
    assertThat(query.getValue().getSortObject().get("purchasedAt")).isEqualTo(1);
  }

  private static PlanPaymentOrder order() {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId("order-1");
    order.setShopId("shop-1");
    order.setItems(List.of(
        line("PLAN", "PROFESSIONAL", 1),
        line("ADDON", "MARKETING_MODULE", 1),
        line("ADDON", "ADDITIONAL_USER", 3),
        line("OCR_TOPUP", "OCR_TOPUP_500", 2)));
    return order;
  }

  private static OrderLine line(String type, String code, int quantity) {
    return OrderLine.builder().type(type).code(code).quantity(quantity).build();
  }

  private static AddOn addOn(String code, AddOnBillingType billing, AddOnGrantType type, PlanFeature feature, int perUnit) {
    return AddOn.builder().code(code).name(code).billingType(billing).grantType(type)
        .grantsFeature(feature).grantsQuantity(perUnit).build();
  }

  @Test
  void renewalStaffStartWithTheNewTerm() {
    Instant start = TERM_END;
    Instant end = Instant.parse("2028-09-01T10:00:00Z");
    PlanTransaction renewal = term("order-1", end);
    renewal.setTermStartsAt(start);
    when(planTransactionRepository.findFirstByPaymentOrderId("order-1")).thenReturn(Optional.of(renewal));

    service.grantForOrder(staffOrder(false, 5, 1, "750.00", null), end);

    assertThat(inserted()).satisfies(staff -> {
      assertThat(staff.getStartsAt()).isEqualTo(start);
      assertThat(staff.getExpiresAt()).isEqualTo(end);
      assertThat(staff.getPlanCode()).isEqualTo("HR_ATTENDANCE");
      assertThat(staff.getGrantedQuantity()).isEqualTo(5);
      assertThat(staff.getAmountPaid()).isEqualByComparingTo("750.00");
      assertThat(staff.getPaidUntil()).isEqualTo(end);
      assertThat(staff.isLive(NOW)).isFalse();
    });
  }

  @Test
  void topUpStaffStartNowAndEndWithThePlan() {
    Instant secondEnd = Instant.parse("2028-09-01T10:00:00Z");
    Instant planEnd = Instant.parse("2029-03-01T10:00:00Z");
    when(planTransactionRepository.findByShopId(eq("shop-1"), any(Sort.class))).thenReturn(List.of(
        term("order-0", TERM_END), term("order-1b", secondEnd), term(null, planEnd)));

    service.grantForOrder(staffOrder(true, 1, 2, "300.00", planEnd), planEnd);

    assertThat(inserted()).satisfies(staff -> {
      assertThat(staff.getStartsAt()).isEqualTo(NOW);
      assertThat(staff.getExpiresAt()).isEqualTo(planEnd);
      // two years are bought, for one person
      assertThat(staff.getQuantity()).isEqualTo(1);
      assertThat(staff.getGrantedQuantity()).isEqualTo(1);
      assertThat(staff.getAmountPaid()).isEqualByComparingTo("300.00");
      assertThat(staff.getPaidUntil()).isEqualTo(secondEnd);
    });
  }

  @Test
  void aRenewalPaidAfterTheTopUpWasPricedDoesNotMoveItsPaidEnd() {
    when(planTransactionRepository.findByShopId(eq("shop-1"), any(Sort.class))).thenReturn(List.of(
        term("order-0", TERM_END), term("order-9", Instant.parse("2028-09-01T10:00:00Z"))));

    service.grantForOrder(staffOrder(true, 1, 1, "150.00", TERM_END), TERM_END);

    assertThat(inserted().getPaidUntil()).isEqualTo(TERM_END);
  }

  @Test
  void payingTwiceForOneOrderGrantsOnce() {
    List<ShopAddOn> stored = new ArrayList<>();
    when(mongoTemplate.insert(any(ShopAddOn.class))).thenAnswer(inv -> {
      ShopAddOn grant = inv.getArgument(0);
      if (stored.stream().anyMatch(s -> s.getSourceOrderId().equals(grant.getSourceOrderId())
          && s.getAddOnCode().equals(grant.getAddOnCode()))) {
        throw new DuplicateKeyException("sourceOrderId_addOnCode");
      }
      stored.add(grant);
      return grant;
    });
    PlanPaymentOrder order = staffOrder(true, 1, 1, "150.00", TERM_END);

    service.grantForOrder(order, TERM_END);
    service.grantForOrder(order, TERM_END);

    assertThat(stored).hasSize(1);
  }

  @Test
  void adminMonthsExtendOnlyTheStaffEndingLast() {
    Instant yearOne = Instant.parse("2027-12-31T00:00:00Z");
    Instant yearTwo = Instant.parse("2028-12-31T00:00:00Z");
    Instant newEnd = Instant.parse("2029-06-30T00:00:00Z");
    ShopAddOn first = staffAddOn("a1", yearOne);
    ShopAddOn second = staffAddOn("a2", yearTwo);
    ShopAddOn otherPlan = staffAddOn("a3", yearTwo);
    otherPlan.setPlanCode("HR_SALARY");
    ShopAddOn revoked = staffAddOn("a4", yearTwo);
    revoked.setRevokedAt(yearOne);
    when(shopAddOnRepository.findByShopId("shop-1")).thenReturn(List.of(first, second, otherPlan, revoked));

    service.extendStaff("shop-1", "HR_ATTENDANCE", yearTwo, newEnd);

    verify(shopAddOnRepository).saveAll(List.of(second));
    assertThat(second.getExpiresAt()).isEqualTo(newEnd);
    assertThat(second.getPaidUntil()).isEqualTo(yearTwo);
    assertThat(first.getExpiresAt()).isEqualTo(yearOne);
    assertThat(otherPlan.getExpiresAt()).isEqualTo(yearTwo);
    assertThat(revoked.getExpiresAt()).isEqualTo(yearTwo);
  }

  @Test
  void anAdminGrantOfStaffNamesItsPlanAndIsWorthNoCredit() {
    AddOn staff = addOn("HR_STAFF", AddOnBillingType.ANNUAL, AddOnGrantType.STAFF, null, 1);
    staff.setPlanCode("HR_ATTENDANCE");

    service.grantByAdmin("shop-1", staff, 2, TERM_END, "admin-1", "goodwill");

    assertThat(inserted()).satisfies(grant -> {
      assertThat(grant.getPlanCode()).isEqualTo("HR_ATTENDANCE");
      assertThat(grant.getAmountPaid()).isEqualByComparingTo("0");
      assertThat(grant.isLive(NOW)).isTrue();
    });
  }

  @Test
  void otherAddOnsCarryNoStaffFields() {
    PlanPaymentOrder order = order();
    order.setItems(List.of(OrderLine.builder().type("ADDON").code("ADDITIONAL_USER").quantity(3)
        .grantType(AddOnGrantType.SEATS).grantsQuantity(1).billingType(AddOnBillingType.ANNUAL)
        .lineTotal(new BigDecimal("1500")).build()));

    service.grantForOrder(order, TERM_END);

    assertThat(inserted()).satisfies(seats -> {
      assertThat(seats.getPlanCode()).isNull();
      assertThat(seats.getStartsAt()).isNull();
      assertThat(seats.getAmountPaid()).isNull();
      assertThat(seats.getPaidUntil()).isNull();
    });
    verifyNoInteractions(planTransactionRepository);
  }

  private ShopAddOn inserted() {
    ArgumentCaptor<ShopAddOn> grant = ArgumentCaptor.forClass(ShopAddOn.class);
    verify(mongoTemplate).insert(grant.capture());
    return grant.getValue();
  }

  private static PlanPaymentOrder staffOrder(boolean addOnOnly, int quantity, int years, String paid, Instant termEnd) {
    PlanPaymentOrder order = order();
    order.setAddOnOnly(addOnOnly);
    order.setTermEndsAt(termEnd);
    order.setItems(List.of(OrderLine.builder().type("ADDON").code("HR_STAFF").name("Extra staff")
        .quantity(quantity).years(years).unitPrice(new BigDecimal("150")).lineTotal(new BigDecimal(paid))
        .grantType(AddOnGrantType.STAFF).grantsQuantity(1).billingType(AddOnBillingType.ANNUAL)
        .planCode("HR_ATTENDANCE").build()));
    return order;
  }

  private static PlanTransaction term(String orderId, Instant endsAt) {
    PlanTransaction tx = new PlanTransaction();
    tx.setPlanCode("HR_ATTENDANCE");
    tx.setPaymentOrderId(orderId);
    tx.setTermEndsAt(endsAt);
    return tx;
  }

  private static ShopAddOn staffAddOn(String id, Instant end) {
    return ShopAddOn.builder().id(id).shopId("shop-1").grantType(AddOnGrantType.STAFF).planCode("HR_ATTENDANCE")
        .grantedQuantity(1).amountPaid(new BigDecimal("150")).expiresAt(end).paidUntil(end).build();
  }
}
