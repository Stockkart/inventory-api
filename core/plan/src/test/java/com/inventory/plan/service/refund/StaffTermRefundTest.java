package com.inventory.plan.service.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.tx.MongoTx;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.domain.repository.ShopSubscriptionRepository;
import com.inventory.plan.mapper.PlanTransactionMapper;
import com.inventory.plan.mapper.PlanTransactionMapperImpl;
import com.inventory.plan.service.EffectivePlanResolver;
import com.inventory.plan.service.EntitlementService;
import com.inventory.plan.service.PlanService;
import com.inventory.plan.service.ShopAddOnService;
import com.inventory.plan.service.ShopSubscriptionService;
import com.inventory.plan.service.StaffCoverage;
import com.inventory.plan.service.UpgradeCreditService;
import com.inventory.plan.service.order.PaymentOrderStateService;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.utils.constants.PricingConstants;
import com.mongodb.client.result.UpdateResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Refunds, upgrades and returns of HR orders through the real services and {@link
 * OrderRefundService} with its plan, add-on and staff steps in order, over stores held in memory.
 */
class StaffTermRefundTest {

  private static final String SHOP = "shop-1";
  private static final String OWED = "STAFF_TERM_REFUND_OWED";

  private final Map<String, ShopAddOn> addOns = new LinkedHashMap<>();
  private final List<PlanTransaction> terms = new ArrayList<>();
  private final List<AuditEntry> audits = new ArrayList<>();
  private final Map<String, PlanPaymentOrder> orders = new HashMap<>();
  private ShopInfo shop = new ShopInfo(SHOP, null, null, "hr");
  private boolean auditDown;

  private final PlanService planService = new PlanService();
  private final ShopAddOnService addOnService = new ShopAddOnService();
  private final EntitlementService entitlementService = new EntitlementService();
  private final OrderRefundService refunds = new OrderRefundService();
  private final StaffCoverage coverage = new StaffCoverage();
  private final UpgradeCreditService upgradeCredit = new UpgradeCreditService();

  private final Plan attendance = plan("att", "HR_ATTENDANCE", "hr");
  private final Plan salary = plan("sal", "HR_SALARY", "hr");
  private final Plan professional = plan("pro", "PROFESSIONAL", null);

  @BeforeEach
  void wire() {
    ShopPort shops = mock(ShopPort.class);
    when(shops.getShop(SHOP)).thenAnswer(inv -> Optional.of(shop));
    doAnswer(inv -> {
      shop = new ShopInfo(SHOP, inv.getArgument(1), inv.getArgument(2), shop.verticalId());
      return null;
    }).when(shops).updatePlan(anyString(), anyString(), any());

    PlanRepository plans = mock(PlanRepository.class);
    for (Plan plan : List.of(attendance, salary, professional)) {
      when(plans.findById(plan.getId())).thenReturn(Optional.of(plan));
    }

    AuditService audit = mock(AuditService.class);
    when(audit.record(any())).thenAnswer(inv -> {
      AuditEntry entry = inv.getArgument(0);
      if (auditDown && OWED.equals(entry.getAction())) {
        throw new IllegalStateException("audit store down");
      }
      audits.add(entry);
      return entry;
    });

    PlanTransactionRepository transactions = transactions();
    ShopAddOnRepository shopAddOns = shopAddOns();
    MongoTx mongoTx = mongoTx();

    set(entitlementService, "shopSubscriptionRepository", mock(ShopSubscriptionRepository.class));
    set(entitlementService, "shopProvider", shops);
    set(entitlementService, "planRepository", plans);
    set(entitlementService, "shopAddOnRepository", shopAddOns);

    set(coverage, "planTransactionRepository", transactions);

    EffectivePlanResolver catalogue = mock(EffectivePlanResolver.class);
    when(catalogue.catalogueFor("hr")).thenReturn(List.of(attendance, salary));
    set(upgradeCredit, "shopProvider", shops);
    set(upgradeCredit, "planRepository", plans);
    set(upgradeCredit, "planTransactionRepository", transactions);
    set(upgradeCredit, "effectivePlanResolver", catalogue);
    set(upgradeCredit, "shopAddOnRepository", shopAddOns);

    set(addOnService, "shopAddOnRepository", shopAddOns);
    set(addOnService, "mongoTemplate", mongoTemplate());
    set(addOnService, "entitlementService", entitlementService);
    set(addOnService, "staffCoverage", coverage);
    set(addOnService, "planTransactionRepository", transactions);

    PlanTransactionMapper mapper = new PlanTransactionMapperImpl();
    set(planService, "planRepository", plans);
    set(planService, "shopProvider", shops);
    set(planService, "planTransactionRepository", transactions);
    set(planService, "planTransactionMapper", mapper);
    set(planService, "shopSubscriptionService", mock(ShopSubscriptionService.class));
    set(planService, "entitlementService", entitlementService);
    set(planService, "shopAddOnService", addOnService);
    set(planService, "metrics", mock(MetricsWrapper.class));
    set(planService, "mongoTx", mongoTx);

    PlanRevokeStep planStep = new PlanRevokeStep();
    set(planStep, "planService", planService);
    AddOnRevokeStep addOnStep = new AddOnRevokeStep();
    set(addOnStep, "shopAddOnService", addOnService);
    StaffTermRefundStep staffStep = new StaffTermRefundStep();
    set(staffStep, "planRepository", plans);
    set(staffStep, "shopProvider", shops);
    set(staffStep, "shopAddOnService", addOnService);
    set(staffStep, "auditService", audit);
    set(staffStep, "mongoTx", mongoTx);

    PaymentOrderStateService state = mock(PaymentOrderStateService.class);
    when(state.markRefunded(anyString(), any(), any(), any(), any())).thenAnswer(inv -> {
      PlanPaymentOrder order = orders.get(inv.<String>getArgument(0));
      if (PlanPaymentConstants.STATUS_REFUNDED.equals(order.getStatus())) {
        return Optional.empty();
      }
      order.setStatus(PlanPaymentConstants.STATUS_REFUNDED);
      order.setRefundedByUserId(inv.getArgument(3));
      return Optional.of(order);
    });
    PlanPaymentOrderRepository orderRepository = mock(PlanPaymentOrderRepository.class);
    when(orderRepository.findById(anyString())).thenAnswer(inv -> Optional.of(orders.get(inv.<String>getArgument(0))));
    set(refunds, "orderRepository", orderRepository);
    set(refunds, "stateService", state);
    set(refunds, "auditService", audit);
    set(refunds, "steps", List.of(planStep, addOnStep, staffStep));
  }

  @Test
  void refundingAnEarlyRenewalEndsTopUpStaffWithTheRestoredPlan() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    topUp("top-up", attendance, 1, 2, "300.00");
    PlanTransaction yearOne = term("plan-1");

    refund("plan-2");

    assertThat(shop.planExpiryDate()).isEqualTo(yearOne.getTermEndsAt());
    assertThat(staffOf("top-up")).satisfies(staff -> {
      assertThat(staff.getExpiresAt()).isEqualTo(yearOne.getTermEndsAt());
      assertThat(staff.getPaidUntil()).isEqualTo(yearOne.getTermEndsAt());
      assertThat(staff.getAmountPaid()).isEqualByComparingTo("150.00");
      assertThat(staff.getRevokedAt()).isNull();
    });
    assertThat(owed()).singleElement().satisfies(entry -> {
      assertThat(entry.getTargetType()).isEqualTo("PLAN_ORDER");
      assertThat(entry.getTargetId()).isEqualTo("top-up");
      assertThat(entry.getSource()).isEqualTo(AuditSource.ADMIN_UI);
      assertThat(entry.getActorUserId()).isEqualTo("admin-1");
      assertThat(entry.getAfter()).containsEntry("shopId", SHOP).containsEntry("refundedOrderId", "plan-2")
          .containsEntry("addOnId", staffOf("top-up").getId())
          .containsEntry("amountOwed", new BigDecimal("150.00"));
    });

    // the next renewal's extra staff replace the topped-up ones, they do not add to them
    buyPlan("plan-3", attendance, 1);
    PlanTransaction next = term("plan-3");
    assertThat(next.getTermStartsAt()).isEqualTo(yearOne.getTermEndsAt());
    long counting = addOns.values().stream()
        .filter(staff -> staff.isLive(next.getTermStartsAt().plusSeconds(1)))
        .mapToInt(ShopAddOn::getGrantedQuantity).sum();
    assertThat(attendance.getStaffLimit() + counting).isEqualTo(4);
    // and until then the shop keeps what it has
    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(4);
  }

  @Test
  void staffBoughtWithTheRefundedRenewalAreNotOwedAgain() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 2);

    refund("plan-2");

    assertThat(staffOf("plan-2").getRevokedAt()).isNotNull();
    assertThat(owed()).isEmpty();
  }

  @Test
  void aRetryAfterAFailedStepRecordsTheAmountOnce() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    topUp("top-up", attendance, 1, 2, "300.00");
    ShopAddOn before = staffOf("top-up");

    auditDown = true;
    assertThatThrownBy(() -> refund("plan-2")).hasMessage("audit store down");
    assertThat(staffOf("top-up")).isEqualTo(before);
    assertThat(owed()).isEmpty();

    auditDown = false;
    refund("plan-2");
    assertThat(staffOf("top-up").getExpiresAt()).isEqualTo(term("plan-1").getTermEndsAt());
    assertThat(owed()).hasSize(1);
  }

  @Test
  void refundingAPlanTheShopHasLeftOwesNothingForStaff() {
    buyPlan("plan-1", attendance, 0);
    topUp("top-up", attendance, 2, 1, "300.00");
    buyPlan("upgrade", salary, 0);
    ShopAddOn before = staffOf("top-up");

    refund("plan-1");

    assertThat(shop.planId()).isEqualTo("sal");
    assertThat(owed()).isEmpty();
    assertThat(staffOf("top-up")).isEqualTo(before);
  }

  @Test
  void refundingTwiceChangesNothingMore() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    topUp("top-up", attendance, 1, 2, "300.00");
    refund("plan-2");
    ShopAddOn after = staffOf("top-up");

    refund("plan-2");

    assertThat(staffOf("top-up")).isEqualTo(after);
    assertThat(owed()).hasSize(1);
  }

  @Test
  void refundingARenewalOfANormalPlanTouchesNoStaff() {
    shop = new ShopInfo(SHOP, null, null, "pharmacy");
    buyPlan("plan-1", professional, 0);
    buyPlan("plan-2", professional, 0);
    ShopAddOn seats = ShopAddOn.builder().id("seats").shopId(SHOP).grantType(AddOnGrantType.SEATS)
        .sourceOrderId("seats-order").expiresAt(term("plan-2").getTermEndsAt()).build();
    addOns.put("seats", copy(seats));

    refund("plan-2");

    assertThat(shop.planExpiryDate()).isEqualTo(term("plan-1").getTermEndsAt());
    assertThat(addOns.get("seats")).isEqualTo(seats);
    assertThat(owed()).isEmpty();
  }

  /** The only term is refunded, so the plan ends now and none of the separately paid staff is kept. */
  @Test
  void refundingTheOnlyTermOwesTheWholeTopUp() {
    buyPlan("plan-1", attendance, 0);
    topUp("top-up", attendance, 2, 1, "300.00");

    refund("plan-1");

    assertThat(staffOf("top-up").getExpiresAt()).isEqualTo(shop.planExpiryDate());
    assertThat(staffOf("top-up").getAmountPaid()).isEqualByComparingTo("0");
    assertThat(owed()).singleElement()
        .satisfies(entry -> assertThat(entry.getAfter()).containsEntry("amountOwed", new BigDecimal("300.00")));
  }

  @Test
  void aThirdOfAnAmountIsRoundedOnceSoNothingIsLost() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    buyPlan("plan-3", attendance, 0);
    topUp("top-up", attendance, 1, 3, "100.00");

    refund("plan-3");

    assertThat(staffOf("top-up").getAmountPaid()).isEqualByComparingTo("66.67");
    assertThat(owed().get(0).getAfter()).containsEntry("amountOwed", new BigDecimal("33.33"));

    refund("plan-2");

    assertThat(staffOf("top-up").getAmountPaid()).isEqualByComparingTo("33.34");
    assertThat(owed().get(1).getAfter()).containsEntry("amountOwed", new BigDecimal("33.33"));
  }

  @Test
  void staffAnAdminGaveEndWithThePlanButNothingIsOwed() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    addOns.put("gift", ShopAddOn.builder().id("gift").shopId(SHOP).grantType(AddOnGrantType.STAFF)
        .planCode("HR_ATTENDANCE").grantedQuantity(1).amountPaid(BigDecimal.ZERO)
        .expiresAt(shop.planExpiryDate()).build());

    refund("plan-2");

    assertThat(addOns.get("gift").getExpiresAt()).isEqualTo(term("plan-1").getTermEndsAt());
    assertThat(owed()).isEmpty();
  }

  @Test
  void returningToAnOldPlanDoesNotReviveCreditedStaff() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    topUp("top-up", attendance, 1, 2, "300.00");
    // these orders carry no plan amount, so the credit is the staff alone
    assertThat(upgradeCredit.creditFor(SHOP, salary, Instant.now())).isPresent();
    buyPlan("upgrade", salary, 0);
    planEnds("upgrade");

    buyPlan("back", attendance, 0);

    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(3);
    assertThat(upgradeCredit.creditFor(SHOP, salary, Instant.now())).isEmpty();
    assertThat(coverage.paidYearsLeft(SHOP, attendance, Instant.now())).isEqualTo(1);
    // the upgrade paid them back, so nothing is owed for them either
    assertThat(owed()).isEmpty();
  }

  @Test
  void aRetriedReturnToAnOldPlanKeepsTheStaffBoughtWithIt() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("upgrade", salary, 0);
    planEnds("upgrade");
    buyPlan("back", attendance, 2);
    ShopAddOn bought = staffOf("back");

    planService.grantForOrder(orders.get("back"));

    assertThat(staffOf("back")).isEqualTo(bought);
    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(5);
  }

  /** The top-up after the return covers one year, though the old renewal's dates still run. */
  @Test
  void refundingTheReturnSplitsItsTopUpOverTheYearsThatWereCharged() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("upgrade", salary, 0);
    planEnds("upgrade");
    buyPlan("back", attendance, 0);
    buyPlan("back-2", attendance, 0);
    topUp("top-up", attendance, 1, 2, "300.00");

    refund("back-2");

    assertThat(owed()).singleElement()
        .satisfies(entry -> assertThat(entry.getAfter()).containsEntry("amountOwed", new BigDecimal("150.00")));
  }

  @Test
  void refundingTheUpgradeBringsTheOldStaffBack() {
    buyPlan("plan-1", attendance, 0);
    buyPlan("plan-2", attendance, 0);
    topUp("top-up", attendance, 2, 2, "600.00");
    ShopAddOn before = staffOf("top-up");
    buyPlan("upgrade", salary, 0);

    refund("upgrade");

    assertThat(shop.planId()).isEqualTo("att");
    assertThat(staffOf("top-up")).isEqualTo(before);
    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(5);
    assertThat(coverage.paidYearsLeft(SHOP, attendance, Instant.now())).isEqualTo(2);
  }

  @Test
  void anEarlyRenewalKeepsTheStaffOfTheRunningTerm() {
    buyPlan("plan-1", attendance, 2);
    ShopAddOn running = staffOf("plan-1");

    buyPlan("plan-2", attendance, 2);

    assertThat(staffOf("plan-1")).isEqualTo(running);
    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(5);
  }

  @Test
  void buyingARefundedUpgradeAgainKeepsTheStaffBoughtOnIt() throws Exception {
    boughtStaffOnAnUpgradeThatWasRefunded();

    buyPlan("upgrade-2", salary, 0);

    assertStaffKept();
  }

  @Test
  void renewingBeforeBuyingARefundedUpgradeAgainKeepsItsStaff() throws Exception {
    boughtStaffOnAnUpgradeThatWasRefunded();
    buyPlan("plan-2", attendance, 0);

    buyPlan("upgrade-2", salary, 0);

    assertStaffKept();
  }

  /** The pauses keep the purchase times apart: plan terms are dated by the system clock. */
  private void boughtStaffOnAnUpgradeThatWasRefunded() throws Exception {
    buyPlan("plan-1", attendance, 0);
    buyPlan("upgrade", salary, 0);
    Thread.sleep(20);
    topUp("top-up", salary, 1, 1, "150.00");
    Thread.sleep(20);
    refund("upgrade");
    assertThat(shop.planId()).isEqualTo("att");
  }

  private void assertStaffKept() {
    assertThat(staffOf("top-up").isLive(Instant.now())).isTrue();
    assertThat(staffOf("top-up").getAmountPaid()).isEqualByComparingTo("150.00");
    assertThat(entitlementService.resolve(SHOP).staffLimit()).isEqualTo(4);
  }

  // --- what the shop does

  private void planEnds(String orderId) {
    Instant ended = Instant.now().minusSeconds(1);
    term(orderId).setTermEndsAt(ended);
    shop = new ShopInfo(SHOP, shop.planId(), ended, shop.verticalId());
  }

  private void buyPlan(String orderId, Plan plan, int extraStaff) {
    PlanPaymentOrder order = order(orderId, plan);
    order.setDurationMonths(12);
    // as checkout does
    upgradeCredit.creditFor(SHOP, plan, Instant.now()).ifPresent(credit -> order.setUpgradeCredit(credit.amount()));
    if (extraStaff > 0) {
      order.setItems(List.of(staffLine(plan, extraStaff, 1, BigDecimal.valueOf(150L * extraStaff))));
    }
    planService.grantForOrder(order);
    addOnService.grantForOrder(order, term(orderId).getTermEndsAt());
  }

  private void topUp(String orderId, Plan plan, int quantity, int years, String paid) {
    PlanPaymentOrder order = order(orderId, plan);
    order.setAddOnOnly(true);
    order.setTermEndsAt(shop.planExpiryDate());
    order.setItems(List.of(staffLine(plan, quantity, years, new BigDecimal(paid))));
    addOnService.grantForOrder(order, order.getTermEndsAt());
  }

  private void refund(String orderId) {
    refunds.reverse(orders.get(orderId), RefundSource.ADMIN, "asked", "admin-1");
  }

  private PlanPaymentOrder order(String id, Plan plan) {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId(id);
    order.setShopId(SHOP);
    order.setPlanId(plan.getId());
    order.setStatus(PlanPaymentConstants.STATUS_FULFILLED);
    orders.put(id, order);
    return order;
  }

  private static OrderLine staffLine(Plan plan, int quantity, int years, BigDecimal paid) {
    return OrderLine.builder().type(PricingConstants.ITEM_TYPE_ADDON).code(plan.getCode() + "_STAFF")
        .quantity(quantity).years(years).lineTotal(paid).planCode(plan.getCode())
        .grantType(AddOnGrantType.STAFF).grantsQuantity(1).billingType(AddOnBillingType.ANNUAL).build();
  }

  private List<AuditEntry> owed() {
    return audits.stream().filter(entry -> OWED.equals(entry.getAction())).toList();
  }

  private ShopAddOn staffOf(String orderId) {
    return addOns.values().stream().filter(a -> orderId.equals(a.getSourceOrderId())).map(StaffTermRefundTest::copy)
        .findFirst().orElseThrow();
  }

  private PlanTransaction term(String orderId) {
    return terms.stream().filter(t -> orderId.equals(t.getPaymentOrderId())).findFirst().orElseThrow();
  }

  // --- stores

  private PlanTransactionRepository transactions() {
    PlanTransactionRepository repository = mock(PlanTransactionRepository.class);
    when(repository.insert(any(PlanTransaction.class))).thenAnswer(inv -> {
      PlanTransaction tx = inv.getArgument(0);
      tx.setId("tx-" + terms.size());
      // terms bought in one test run may share a millisecond
      tx.setCreatedAt(tx.getCreatedAt().plusMillis(terms.size()));
      terms.add(tx);
      return tx;
    });
    when(repository.existsByPaymentOrderId(anyString())).thenAnswer(inv ->
        terms.stream().anyMatch(t -> inv.getArgument(0).equals(t.getPaymentOrderId())));
    when(repository.findFirstByPaymentOrderId(anyString())).thenAnswer(inv ->
        terms.stream().filter(t -> inv.getArgument(0).equals(t.getPaymentOrderId())).findFirst());
    when(repository.findByShopId(anyString(), any(Sort.class))).thenAnswer(inv -> {
      Comparator<PlanTransaction> byCreated = Comparator.comparing(PlanTransaction::getCreatedAt);
      boolean newestFirst = inv.<Sort>getArgument(1).stream().anyMatch(Sort.Order::isDescending);
      return terms.stream().sorted(newestFirst ? byCreated.reversed() : byCreated).toList();
    });
    return repository;
  }

  private ShopAddOnRepository shopAddOns() {
    ShopAddOnRepository repository = mock(ShopAddOnRepository.class);
    when(repository.findByShopId(SHOP))
        .thenAnswer(inv -> addOns.values().stream().map(StaffTermRefundTest::copy).toList());
    when(repository.saveAll(any())).thenAnswer(inv -> {
      inv.<Iterable<ShopAddOn>>getArgument(0).forEach(addOn -> addOns.put(addOn.getId(), copy(addOn)));
      return List.of();
    });
    return repository;
  }

  private MongoTemplate mongoTemplate() {
    MongoTemplate template = mock(MongoTemplate.class);
    when(template.insert(any(ShopAddOn.class))).thenAnswer(inv -> {
      ShopAddOn addOn = inv.getArgument(0);
      addOn.setId("add-on-" + addOns.size());
      addOns.put(addOn.getId(), copy(addOn));
      return addOn;
    });
    // only the refund's "revoke what this order granted" goes through here
    when(template.updateMulti(any(Query.class), any(Update.class), any(Class.class))).thenAnswer(inv -> {
      Document query = inv.<Query>getArgument(0).getQueryObject();
      Document set = inv.<Update>getArgument(1).getUpdateObject().get("$set", Document.class);
      if (!set.containsKey("revokedAt")) {
        return UpdateResult.acknowledged(0, 0L, null);
      }
      List<ShopAddOn> hit = addOns.values().stream()
          .filter(a -> Objects.equals(a.getSourceOrderId(), query.get("sourceOrderId")) && a.getRevokedAt() == null)
          .toList();
      hit.forEach(a -> {
        a.setRevokedAt(set.get("revokedAt", Instant.class));
        a.setExpiresAt(set.get("expiresAt", Instant.class));
      });
      return UpdateResult.acknowledged(hit.size(), (long) hit.size(), null);
    });
    return template;
  }

  /** Runs the work, and puts the add-ons and audit entries back when it throws. */
  private MongoTx mongoTx() {
    MongoTx mongoTx = mock(MongoTx.class);
    doAnswer(inv -> {
      Map<String, ShopAddOn> before = new LinkedHashMap<>();
      addOns.forEach((id, addOn) -> before.put(id, copy(addOn)));
      List<AuditEntry> auditsBefore = List.copyOf(audits);
      try {
        inv.<Runnable>getArgument(2).run();
      } catch (RuntimeException e) {
        addOns.clear();
        addOns.putAll(before);
        audits.clear();
        audits.addAll(auditsBefore);
        throw e;
      }
      return null;
    }).when(mongoTx).run(anyString(), anyString(), any(Runnable.class));
    return mongoTx;
  }

  private static ShopAddOn copy(ShopAddOn addOn) {
    ShopAddOn copy = new ShopAddOn();
    BeanUtils.copyProperties(addOn, copy);
    return copy;
  }

  private static Plan plan(String id, String code, String verticalId) {
    Plan plan = new Plan();
    plan.setId(id);
    plan.setCode(code);
    plan.setPlanName(code);
    plan.setVerticalId(verticalId);
    plan.setStaffLimit("hr".equals(verticalId) ? 3 : null);
    return plan;
  }

  private static void set(Object target, String field, Object value) {
    ReflectionTestUtils.setField(target, field, value);
  }
}
