package com.inventory.plan.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.ReferralAttribution;
import com.inventory.plan.domain.model.ReferralReward;
import com.inventory.plan.domain.model.ReferralRewardStatus;
import com.inventory.plan.domain.repository.ReferralAttributionRepository;
import com.inventory.plan.domain.repository.ReferralRewardRepository;
import com.inventory.plan.rest.dto.response.AuditShopDetailResponse;
import java.util.Optional;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.AdminShop;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.utils.constants.PlanConstants;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopAddOnSource;
import com.inventory.plan.domain.model.ShopCredit;
import com.inventory.plan.domain.model.ShopSubscription;
import com.inventory.plan.domain.model.SubscriptionStatus;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.domain.repository.ShopCreditRepository;
import com.inventory.plan.domain.repository.ShopSubscriptionRepository;
import com.inventory.plan.rest.dto.response.AuditAddOnRow;
import com.inventory.plan.rest.dto.response.AuditReferredShop;
import com.inventory.plan.rest.dto.response.AuditShopRow;
import com.inventory.plan.rest.dto.response.AuditTermRow;
import com.inventory.plan.rest.dto.response.AuditShopsPageResponse;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.AuditQueryValidator;
import com.inventory.user.api.ShopOwners;
import com.inventory.user.api.ShopOwners.ShopOwner;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShopAuditServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

  @Mock private ShopPort shopPort;
  @Mock private ShopOwners shopOwners;
  @Mock private ShopSubscriptionRepository subscriptionRepository;
  @Mock private ShopAddOnRepository addOnRepository;
  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanTransactionRepository transactionRepository;
  @Mock private ShopCreditRepository creditRepository;
  @Mock private PlanRepository planRepository;
  @Mock private ReferralAttributionRepository attributionRepository;
  @Mock private ReferralRewardRepository rewardRepository;

  @Spy private AuditQueryValidator validator = new AuditQueryValidator();

  @InjectMocks private ShopAuditService service;

  private final List<AdminShop> shops = new ArrayList<>();
  private final List<ShopSubscription> subs = new ArrayList<>();
  private final List<ShopAddOn> addOns = new ArrayList<>();
  private final List<PlanPaymentOrder> orders = new ArrayList<>();
  private final List<PlanTransaction> transactions = new ArrayList<>();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    when(shopPort.adminShops(any(), anyBoolean())).thenAnswer(i -> List.copyOf(shops));
    when(subscriptionRepository.findByShopIdIn(anyCollection())).thenAnswer(i -> List.copyOf(subs));
    when(addOnRepository.findByShopIdIn(anyCollection())).thenAnswer(i -> List.copyOf(addOns));
    when(orderRepository.findByShopIdInAndStatusIn(anyCollection(), anyCollection()))
        .thenAnswer(i -> List.copyOf(orders));
    when(transactionRepository.findByShopIdIn(anyCollection())).thenAnswer(i -> List.copyOf(transactions));
    when(creditRepository.findBalancesByIdIn(anyCollection())).thenReturn(List.of());
    when(planRepository.findAllById(anyCollection())).thenReturn(List.of());
    when(shopOwners.ownersOf(anyCollection())).thenReturn(Map.of());
  }

  private ShopAuditQuery query(ShopDisplayStatus status, Integer expiring, ShopAuditSort sort, int page, int size) {
    return new ShopAuditQuery(null, status, expiring, null, null, false, sort, page, size);
  }

  private ShopAuditQuery all() {
    return query(null, null, ShopAuditSort.EXPIRES_AT, 0, 100);
  }

  private void shop(String id, String name, Instant shopExpiry) {
    shops.add(new ShopPort.AdminShop(id, name, "APPROVED", true, "9812345612", id + "@x.in", null, shopExpiry,
        NOW, null));
  }

  private void sub(String shopId, SubscriptionStatus status, Instant expiresAt, String planId) {
    subs.add(ShopSubscription.builder().id(shopId).shopId(shopId).status(status).expiresAt(expiresAt)
        .planId(planId).build());
  }

  private void paidOrder(String shopId, String amount, String paidAt) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId("o-" + shopId + paidAt);
    o.setShopId(shopId);
    o.setAmount(new BigDecimal(amount));
    o.setWalletCredit(BigDecimal.ZERO);
    o.setStatus(PlanPaymentConstants.STATUS_FULFILLED);
    o.setPaidAt(Instant.parse(paidAt));
    orders.add(o);
  }

  private ShopAddOn addOn(String shopId, String code, Instant expiresAt, Instant revokedAt) {
    return ShopAddOn.builder().shopId(shopId).addOnCode(code).name(code).quantity(2).grantedQuantity(200)
        .remainingCredits(150).expiresAt(expiresAt).revokedAt(revokedAt).source(ShopAddOnSource.ORDER).build();
  }

  @Test
  void shopWithoutSubscriptionIsListedAsNone() {
    Instant shopDate = NOW.plusSeconds(3 * 86400);
    shop("s1", "Alpha", shopDate);

    AuditShopRow row = service.list(all()).getEntries().get(0);

    assertThat(row.getStatus()).isEqualTo(ShopDisplayStatus.NONE);
    assertThat(row.isExpiryMismatch()).isTrue();
    assertThat(row.getExpiresAt()).isEqualTo(shopDate);
    assertThat(row.getDaysLeft()).isEqualTo(3);
  }

  @Test
  void shopWithNoDatesAndNoSubscriptionHasNullDaysLeft() {
    shop("s1", "Alpha", null);

    AuditShopRow row = service.list(all()).getEntries().get(0);

    assertThat(row.getExpiresAt()).isNull();
    assertThat(row.getDaysLeft()).isNull();
  }

  @Test
  void summaryIgnoresFiltersExceptIncludeInactive() {
    shop("s1", "A", NOW.plusSeconds(86400));
    shop("s2", "B", NOW.plusSeconds(86400));
    sub("s1", SubscriptionStatus.TRIAL, NOW.plusSeconds(86400), null);
    sub("s2", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    paidOrder("s2", "100", "2026-11-01T00:00:00Z");

    AuditShopsPageResponse page = service.list(query(ShopDisplayStatus.ACTIVE, 7, ShopAuditSort.NAME, 0, 1));

    assertThat(page.getTotalItems()).isEqualTo(1);
    assertThat(page.getSummary().getTotal()).isEqualTo(2);
    assertThat(page.getSummary().getTrial()).isEqualTo(1);
    assertThat(page.getSummary().getActivePaid()).isEqualTo(1);
    verify(shopPort).adminShops(null, false);
  }

  @Test
  void expiringWithinDaysIncludesTrialAndActiveOnly() {
    shop("trial", "T", null);
    shop("active", "A", null);
    shop("ended", "E", null);
    shop("later", "L", null);
    sub("trial", SubscriptionStatus.TRIAL, NOW.plusSeconds(2 * 86400), null);
    sub("active", SubscriptionStatus.ACTIVE, NOW.plusSeconds(7 * 86400), null);
    sub("ended", SubscriptionStatus.EXPIRED, NOW.minusSeconds(86400), null);
    sub("later", SubscriptionStatus.ACTIVE, NOW.plusSeconds(8 * 86400), null);

    AuditShopsPageResponse page = service.list(query(null, 7, ShopAuditSort.NAME, 0, 100));

    assertThat(page.getEntries()).extracting(AuditShopRow::getShopId).containsExactly("active", "trial");
    assertThat(page.getSummary().getExpiringIn7Days()).isEqualTo(2);
    assertThat(page.getSummary().getExpiringIn30Days()).isEqualTo(3);
  }

  @Test
  void trialEndedAndPlanExpiredAreSplit() {
    shop("never", "Never", null);
    shop("paid", "Paid", null);
    sub("never", SubscriptionStatus.EXPIRED, NOW.minusSeconds(86400), null);
    sub("paid", SubscriptionStatus.ACTIVE, NOW.minusSeconds(86400), null);
    paidOrder("paid", "500", "2026-10-01T00:00:00Z");

    AuditShopsPageResponse page = service.list(all());

    assertThat(page.getEntries()).extracting(AuditShopRow::getShopId, AuditShopRow::getStatus)
        .containsExactlyInAnyOrder(
            tuple("never", ShopDisplayStatus.TRIAL_ENDED),
            tuple("paid", ShopDisplayStatus.PLAN_EXPIRED));
    assertThat(page.getSummary().getTrialEnded()).isEqualTo(1);
    assertThat(page.getSummary().getPlanExpired()).isEqualTo(1);
  }

  @Test
  void revokedAndExpiredAddOnsAreNotActive() {
    shop("s1", "A", null);
    sub("s1", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    addOns.add(addOn("s1", "LIVE", NOW.plusSeconds(86400), null));
    addOns.add(addOn("s1", "FOREVER", null, null));
    addOns.add(addOn("s1", "EXPIRED", NOW.minusSeconds(60), null));
    addOns.add(addOn("s1", "REVOKED", NOW.plusSeconds(86400), NOW.minusSeconds(60)));

    AuditShopRow row = service.list(all()).getEntries().get(0);

    assertThat(row.getActiveAddOns()).extracting(a -> a.getCode()).containsExactly("LIVE", "FOREVER");
    assertThat(service.list(new ShopAuditQuery(null, null, null, null, true, false, ShopAuditSort.NAME, 0, 10))
        .getTotalItems()).isEqualTo(1);
    assertThat(service.list(new ShopAuditQuery(null, null, null, null, false, false, ShopAuditSort.NAME, 0, 10))
        .getTotalItems()).isZero();
  }

  @Test
  void ownersAreReadOncePerPage() {
    for (int i = 1; i <= 5; i++) {
      shop("s" + i, "Shop " + i, NOW.plusSeconds(i * 86400L));
    }
    when(shopOwners.ownersOf(anyCollection()))
        .thenReturn(Map.of("s1", new ShopOwner("u1", "Ravi", "9811111111", "r@x.in")));

    AuditShopsPageResponse page = service.list(query(null, null, ShopAuditSort.EXPIRES_AT, 0, 2));

    verify(shopOwners, times(1)).ownersOf(List.of("s1", "s2"));
    assertThat(page.getEntries().get(0).getOwnerName()).isEqualTo("Ravi");
    assertThat(page.getEntries().get(1).getOwnerName()).isNull();
    assertThat(page.getTotalPages()).isEqualTo(3);
  }

  @Test
  void ownersAreNotReadForAnEmptyPage() {
    service.list(all());

    verify(shopOwners, never()).ownersOf(anyCollection());
  }

  @Test
  void defaultSortIsExpiryAscendingNullsLastThenName() {
    shop("a", "Zed", NOW.plusSeconds(5 * 86400));
    shop("b", "Beta", NOW.plusSeconds(1 * 86400));
    shop("c", "alpha", NOW.plusSeconds(86400));
    shop("d", "None", null);
    sub("a", SubscriptionStatus.ACTIVE, NOW.plusSeconds(5 * 86400), null);
    sub("b", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    sub("c", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);

    List<AuditShopRow> rows = service.list(all()).getEntries();

    assertThat(rows).extracting(AuditShopRow::getShopId).containsExactly("c", "b", "a", "d");
  }

  @Test
  void lastPaidAtSortsNewestFirstNeverPaidLast() {
    shop("a", "A", null);
    shop("b", "B", null);
    shop("c", "C", null);
    paidOrder("a", "100", "2026-10-01T00:00:00Z");
    paidOrder("b", "100", "2026-11-01T00:00:00Z");

    List<AuditShopRow> rows = service.list(query(null, null, ShopAuditSort.LAST_PAID_AT, 0, 10)).getEntries();

    assertThat(rows).extracting(AuditShopRow::getShopId).containsExactly("b", "a", "c");
  }

  @Test
  void planComesFromTheSubscriptionAndTrialHasNone() {
    shop("s1", "A", null);
    shop("s2", "B", null);
    sub("s1", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), "p1");
    sub("s2", SubscriptionStatus.TRIAL, NOW.plusSeconds(86400), null);
    Plan plan = new Plan();
    plan.setId("p1");
    plan.setCode("PRO");
    plan.setPlanName("Pro");
    when(planRepository.findAllById(anyCollection())).thenReturn(List.of(plan));

    List<AuditShopRow> rows = service.list(all()).getEntries();

    assertThat(rows.get(0).getPlanCode()).isEqualTo("PRO");
    assertThat(rows.get(0).getPlanName()).isEqualTo("Pro");
    assertThat(rows.get(1).getPlanCode()).isNull();
    verify(planRepository, times(1)).findAllById(anyCollection());
  }

  @Test
  void walletAvailableDefaultsToZero() {
    shop("s1", "A", null);
    shop("s2", "B", null);
    when(creditRepository.findBalancesByIdIn(anyCollection())).thenReturn(List.of(
        ShopCredit.builder().shopId("s1").availableBalance(new BigDecimal("250.00")).build()));

    List<AuditShopRow> rows = service.list(query(null, null, ShopAuditSort.NAME, 0, 10)).getEntries();

    assertThat(rows.get(0).getWalletAvailable()).isEqualByComparingTo("250");
    assertThat(rows.get(1).getWalletAvailable()).isEqualByComparingTo("0");
  }

  @Test
  void csvHasRowsAddOnTextAndOwners() {
    shop("s1", "=Evil", NOW.plusSeconds(86400));
    sub("s1", SubscriptionStatus.ACTIVE, Instant.parse("2026-12-08T10:00:00Z"), null);
    addOns.add(addOn("s1", "OCR", Instant.parse("2027-01-05T10:00:00Z"), null));
    addOns.add(addOn("s1", "SEATS", null, null));
    when(shopOwners.ownersOf(anyCollection()))
        .thenReturn(Map.of("s1", new ShopOwner("u1", "Ravi", "9811111111", "r@x.in")));

    String csv = new String(service.csv(all()), StandardCharsets.UTF_8);

    assertThat(csv).contains("Shop ID,Shop,Shop state");
    assertThat(csv).contains("'=Evil");
    assertThat(csv).contains("OCR ×2 (remaining 150, until 05 Jan 2027); SEATS ×2 (remaining 150)");
    assertThat(csv).contains("Ravi,9811111111");
    verify(shopOwners, times(1)).ownersOf(anyCollection());
  }

  @Test
  void csvIsCappedAt5000Rows() {
    for (int i = 0; i < 5003; i++) {
      shops.add(new ShopPort.AdminShop(String.format("s%05d", i), "Shop", "APPROVED", true, null, null, null,
          null, NOW, null));
    }

    String csv = new String(service.csv(all()), StandardCharsets.UTF_8);

    assertThat(csv.split("\r\n")).hasSize(5001);
    assertThat(csv).contains("s04999").doesNotContain("s05000");
  }

  private PlanTransaction tx(String shopId, String paymentOrderId, String method, String amount) {
    PlanTransaction t = new PlanTransaction();
    t.setShopId(shopId);
    t.setPaymentOrderId(paymentOrderId);
    t.setPaymentMethod(method);
    t.setAmount(new BigDecimal(amount));
    t.setCreatedAt(Instant.parse("2026-11-02T00:00:00Z"));
    transactions.add(t);
    return t;
  }

  @Test
  void deactivatedShopShowsDeactivatedState() {
    shops.add(new ShopPort.AdminShop("off", "Off", "APPROVED", false, null, null, null, null, NOW, null));
    shop("on", "On", null);

    List<AuditShopRow> rows = service.list(
        new ShopAuditQuery(null, null, null, null, null, true, ShopAuditSort.NAME, 0, 10)).getEntries();

    assertThat(rows).extracting(AuditShopRow::getShopId, AuditShopRow::getShopState)
        .containsExactly(tuple("off", "DEACTIVATED"), tuple("on", "APPROVED"));
    assertThat(new String(service.csv(
        new ShopAuditQuery(null, null, null, null, null, true, ShopAuditSort.NAME, 0, 10)),
        StandardCharsets.UTF_8)).contains("DEACTIVATED");
  }

  @Test
  void linkedTransactionIsNotCountedTwice() {
    shop("s1", "A", null);
    sub("s1", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    paidOrder("s1", "500", "2026-11-01T00:00:00Z");
    tx("s1", orders.get(0).getId(), "UPI", "500");

    assertThat(service.list(all()).getEntries().get(0).getLifetimePaid()).isEqualByComparingTo("500");
  }

  @Test
  void legacyRowWithoutOrderIsCounted() {
    shop("s1", "A", null);
    sub("s1", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    tx("s1", "", "UPI", "300");

    AuditShopRow row = service.list(all()).getEntries().get(0);

    assertThat(row.getLifetimePaid()).isEqualByComparingTo("300");
    assertThat(row.getLifetimePaidCash()).isEqualByComparingTo("300");
    assertThat(row.getLastPaidAmount()).isEqualByComparingTo("300");
  }

  @Test
  void adminGrantOnlyExpiredShopIsTrialEndedWithZeroLifetime() {
    shop("s1", "A", null);
    sub("s1", SubscriptionStatus.EXPIRED, NOW.minusSeconds(86400), null);
    tx("s1", null, PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "0");

    AuditShopRow row = service.list(all()).getEntries().get(0);

    assertThat(row.getStatus()).isEqualTo(ShopDisplayStatus.TRIAL_ENDED);
    assertThat(row.getLifetimePaid()).isEqualByComparingTo("0");
  }

  @Test
  void rawParametersAreValidatedByTheService() {
    assertThatThrownBy(
        () -> service.list(null, "BOGUS", null, null, null, null, null, null, null))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void detailIncludesGrantsAndRefundedTermsTagged() {
    shop("s1", "Alpha", null);
    sub("s1", SubscriptionStatus.ACTIVE, NOW.plusSeconds(86400), null);
    PlanTransaction grant = tx("s1", null, PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "0");
    grant.setCreatedAt(Instant.parse("2026-10-01T00:00:00Z"));
    PlanTransaction refunded = tx("s1", "o-r", "UPI", "500");
    refunded.setCreatedAt(Instant.parse("2026-11-01T00:00:00Z"));
    refunded.setRefundedAt(Instant.parse("2026-11-02T00:00:00Z"));
    PlanTransaction paid = tx("s1", "o-p", "UPI", "900");
    paid.setCreatedAt(Instant.parse("2026-12-01T00:00:00Z"));
    paidOrder("s1", "900", "2026-12-01T00:00:00Z");

    AuditShopDetailResponse detail = service.detail("s1");

    assertThat(detail.getShop().getShopId()).isEqualTo("s1");
    assertThat(detail.getSubscriptionHistory())
        .extracting(AuditTermRow::getPaymentOrderId, AuditTermRow::getTag)
        .containsExactly(tuple("o-p", AuditTermTag.PAID), tuple("o-r", AuditTermTag.REFUNDED),
            tuple(null, AuditTermTag.GRANT));
    assertThat(detail.getWallet().getAvailable()).isEqualByComparingTo("0");
  }

  @Test
  void anAddOnThatHasNotStartedShowsWhenItStarts() {
    shop("s1", "Alpha", null);
    ShopAddOn nextTerm = addOn("s1", "HR_STAFF", NOW.plusSeconds(172800), null);
    nextTerm.setStartsAt(NOW.plusSeconds(86400));
    addOns.add(nextTerm);

    AuditShopDetailResponse detail = service.detail("s1");

    assertThat(detail.getAllAddOns()).singleElement().satisfies(row -> {
      assertThat(row.getActive()).isFalse();
      assertThat(row.getStartsAt()).isEqualTo(NOW.plusSeconds(86400));
    });
  }

  @Test
  void detailIncludesRevokedAddOnsFlaggedInactive() {
    shop("s1", "Alpha", null);
    Instant revoked = NOW.minusSeconds(3600);
    addOns.add(addOn("s1", "LIVE", NOW.plusSeconds(86400), null));
    addOns.add(addOn("s1", "REVOKED", NOW.plusSeconds(86400), revoked));
    addOns.add(addOn("s1", "EXPIRED", NOW.minusSeconds(86400), null));

    AuditShopDetailResponse detail = service.detail("s1");

    assertThat(detail.getAllAddOns()).extracting(AuditAddOnRow::getCode, AuditAddOnRow::getActive)
        .containsExactlyInAnyOrder(tuple("LIVE", true), tuple("REVOKED", false), tuple("EXPIRED", false));
    assertThat(detail.getAllAddOns()).filteredOn(a -> "REVOKED".equals(a.getCode()))
        .extracting(AuditAddOnRow::getRevokedAt).containsExactly(revoked);
  }

  @Test
  void detailReferralAndWallet() {
    shop("s1", "Alpha", null);
    when(attributionRepository.findByRefereeShopId("s1")).thenReturn(Optional.of(
        ReferralAttribution.builder().refereeShopId("s1").referrerShopId("r1").build()));
    when(rewardRepository.findByReferrerShopIdOrderByCreatedAtDesc("s1")).thenReturn(List.of(
        ReferralReward.builder().referrerShopId("s1").refereeShopId("c1").rewardAmount(new BigDecimal("50"))
            .status(ReferralRewardStatus.CREDITED).createdAt(NOW).creditedAt(NOW).build()));
    when(shopPort.referralShops(anyCollection())).thenReturn(List.of(
        new ShopPort.ReferralShop("r1", "Referrer", "R1", null, null),
        new ShopPort.ReferralShop("c1", "Child", "C1", null, null)));
    when(creditRepository.findBalancesByIdIn(anyCollection())).thenReturn(List.of(ShopCredit.builder().shopId("s1")
        .availableBalance(new BigDecimal("70")).reservedBalance(new BigDecimal("5")).build()));

    AuditShopDetailResponse detail = service.detail("s1");

    assertThat(detail.getReferral().getReferredBy()).isEqualTo("Referrer");
    assertThat(detail.getReferral().getReferredShops())
        .extracting(AuditReferredShop::getRefereeShopName, AuditReferredShop::getStatus)
        .containsExactly(tuple("Child", ReferralRewardStatus.CREDITED));
    assertThat(detail.getWallet().getAvailable()).isEqualByComparingTo("70");
    assertThat(detail.getWallet().getReserved()).isEqualByComparingTo("5");
    assertThat(detail.getWallet().getOutstandingClawback()).isEqualByComparingTo("0");
  }

  @Test
  void detailToleratesReferralShopsWithoutAName() {
    shop("s1", "Alpha", null);
    when(attributionRepository.findByRefereeShopId("s1")).thenReturn(Optional.empty());
    when(rewardRepository.findByReferrerShopIdOrderByCreatedAtDesc("s1")).thenReturn(List.of(
        ReferralReward.builder().referrerShopId("s1").refereeShopId("c1").rewardAmount(new BigDecimal("50"))
            .status(ReferralRewardStatus.CREDITED).createdAt(NOW).creditedAt(NOW).build()));
    when(shopPort.referralShops(anyCollection())).thenReturn(List.of(
        new ShopPort.ReferralShop("c1", null, "C1", null, null)));

    AuditShopDetailResponse detail = service.detail("s1");

    assertThat(detail.getReferral().getReferredShops())
        .extracting(AuditReferredShop::getRefereeShopName).containsExactly((String) null);
  }

  @Test
  void unknownShopIs404() {
    shop("s1", "Alpha", null);

    assertThatThrownBy(() -> service.detail("nope")).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aRowCarriesTheShopsBusinessType() {
    ShopPort.AdminShop shop = new ShopPort.AdminShop("h", "Hr", "APPROVED", true, null, null, null, null, NOW, "hr");
    ShopAuditRows.Data data = new ShopAuditRows.Data(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

    assertThat(ShopAuditRows.build(shop, data, NOW).getVerticalId()).isEqualTo("hr");
  }
}
