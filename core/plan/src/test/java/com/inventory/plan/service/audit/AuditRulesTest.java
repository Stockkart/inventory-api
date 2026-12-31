package com.inventory.plan.service.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.domain.model.SubscriptionStatus;
import com.inventory.plan.service.audit.AuditRules.Lifetime;
import com.inventory.plan.utils.constants.PlanConstants;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuditRulesTest {

  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

  private static PlanPaymentOrder order(String amount, String wallet, String status, String paidAt) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId("o-" + paidAt);
    o.setAmount(new BigDecimal(amount));
    o.setWalletCredit(new BigDecimal(wallet));
    o.setStatus(status);
    o.setPaidAt(Instant.parse(paidAt));
    return o;
  }

  private static PlanTransaction tx(String method, String amount, String createdAt) {
    PlanTransaction t = new PlanTransaction();
    t.setPaymentMethod(method);
    t.setAmount(new BigDecimal(amount));
    t.setCreatedAt(Instant.parse(createdAt));
    return t;
  }

  @Test
  void adminGrantIsNeverPaid() {
    PlanTransaction grant = tx(PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "0", "2026-11-01T00:00:00Z");

    assertThat(AuditRules.kindOf(grant)).isEqualTo(AuditKind.GRANT);
    assertThat(AuditRules.isPaidPayment(grant)).isFalse();
  }

  @Test
  void adminGrantWithAmountIsStillNotPaid() {
    PlanTransaction grant = tx(PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "999", "2026-11-01T00:00:00Z");

    assertThat(AuditRules.isPaidPayment(grant)).isFalse();
  }

  @Test
  void legacyRowIsPaidWhenAmountPositiveAndNotRefunded() {
    PlanTransaction legacy = tx("UPI", "500", "2026-11-01T00:00:00Z");

    assertThat(AuditRules.kindOf(legacy)).isEqualTo(AuditKind.LEGACY);
    assertThat(AuditRules.isPaidPayment(legacy)).isTrue();
  }

  @Test
  void refundedLegacyRowIsNotPaid() {
    PlanTransaction legacy = tx("UPI", "500", "2026-11-01T00:00:00Z");
    legacy.setRefundedAt(Instant.parse("2026-11-02T00:00:00Z"));

    assertThat(AuditRules.isPaidPayment(legacy)).isFalse();
  }

  @Test
  void grantOnlyExpiredShopIsTrialEnded() {
    assertThat(AuditRules.displayStatus(SubscriptionStatus.EXPIRED, NOW.minusSeconds(60), NOW, false))
        .isEqualTo(ShopDisplayStatus.TRIAL_ENDED);
  }

  @Test
  void paidExpiredShopIsPlanExpired() {
    assertThat(AuditRules.displayStatus(SubscriptionStatus.EXPIRED, NOW.minusSeconds(60), NOW, true))
        .isEqualTo(ShopDisplayStatus.PLAN_EXPIRED);
  }

  @Test
  void lapsedButNotYetMarkedExpiredIsExpired() {
    Instant past = NOW.minusSeconds(3600);

    assertThat(AuditRules.displayStatus(SubscriptionStatus.TRIAL, past, NOW, false))
        .isEqualTo(ShopDisplayStatus.TRIAL_ENDED);
    assertThat(AuditRules.displayStatus(SubscriptionStatus.ACTIVE, past, NOW, true))
        .isEqualTo(ShopDisplayStatus.PLAN_EXPIRED);
  }

  @Test
  void liveAndOtherStatusesMap() {
    Instant future = NOW.plusSeconds(3600);

    assertThat(AuditRules.displayStatus(SubscriptionStatus.TRIAL, future, NOW, false))
        .isEqualTo(ShopDisplayStatus.TRIAL);
    assertThat(AuditRules.displayStatus(SubscriptionStatus.ACTIVE, future, NOW, true))
        .isEqualTo(ShopDisplayStatus.ACTIVE);
    assertThat(AuditRules.displayStatus(SubscriptionStatus.CANCELLED, future, NOW, true))
        .isEqualTo(ShopDisplayStatus.CANCELLED);
    assertThat(AuditRules.displayStatus(null, null, NOW, false)).isEqualTo(ShopDisplayStatus.NONE);
  }

  @Test
  void walletOnlyOrderIsPaid() {
    PlanPaymentOrder o = order("0", "500", PlanPaymentConstants.STATUS_FULFILLED, "2026-11-05T00:00:00Z");

    assertThat(AuditRules.isPaidPayment(o)).isTrue();
    Lifetime life = AuditRules.lifetime(List.of(o), List.of());
    assertThat(life.wallet()).isEqualByComparingTo("500");
    assertThat(life.cash()).isEqualByComparingTo("0");
    assertThat(life.lastPaidAmount()).isEqualByComparingTo("500");
  }

  @Test
  void partCashPartWalletFullyRefundedIsNotPaid() {
    PlanPaymentOrder o = order("300", "200", PlanPaymentConstants.STATUS_REFUNDED, "2026-11-05T00:00:00Z");
    o.setRefundSource(RefundSource.ADMIN);

    assertThat(AuditRules.isPaidPayment(o)).isFalse();
    assertThat(AuditRules.lifetime(List.of(o), List.of()).total()).isEqualByComparingTo("0");
  }

  @Test
  void unsoldOrderIsNotPaid() {
    PlanPaymentOrder o = order("300", "0", PlanPaymentConstants.STATUS_CREATED, "2026-11-05T00:00:00Z");

    assertThat(AuditRules.isPaidPayment(o)).isFalse();
  }

  @Test
  void zeroLifetimeMeansNeverPaid() {
    PlanPaymentOrder refunded = order("300", "0", PlanPaymentConstants.STATUS_REFUNDED, "2026-11-05T00:00:00Z");
    refunded.setRefundSource(RefundSource.ADMIN);
    PlanPaymentOrder open = order("300", "0", PlanPaymentConstants.STATUS_CREATED, "2026-11-06T00:00:00Z");
    PlanTransaction grant = tx(PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "0", "2026-11-07T00:00:00Z");
    PlanTransaction refundedLegacy = tx("UPI", "500", "2026-11-08T00:00:00Z");
    refundedLegacy.setRefundedAt(Instant.parse("2026-11-09T00:00:00Z"));

    Lifetime life = AuditRules.lifetime(List.of(refunded, open), List.of(grant, refundedLegacy));

    assertThat(life.total()).isEqualByComparingTo("0");
    assertThat(life.lastPaidAt()).isNull();
    assertThat(life.lastPaidAmount()).isNull();
  }

  @Test
  void lifetimeSumsAndTracksNewestPaidPayment() {
    PlanPaymentOrder older = order("1000", "0", PlanPaymentConstants.STATUS_FULFILLED, "2026-10-01T00:00:00Z");
    PlanPaymentOrder newer = order("400", "100", PlanPaymentConstants.STATUS_FULFILLED, "2026-11-01T00:00:00Z");
    PlanTransaction legacy = tx("UPI", "250", "2026-09-01T00:00:00Z");

    Lifetime life = AuditRules.lifetime(List.of(older, newer), List.of(legacy));

    assertThat(life.cash()).isEqualByComparingTo("1650");
    assertThat(life.wallet()).isEqualByComparingTo("100");
    assertThat(life.total()).isEqualByComparingTo("1750");
    assertThat(life.lastPaidAt()).isEqualTo(Instant.parse("2026-11-01T00:00:00Z"));
    assertThat(life.lastPaidAmount()).isEqualByComparingTo("500");
  }

  @Test
  void legacyRowCanBeTheNewestPayment() {
    PlanPaymentOrder o = order("1000", "0", PlanPaymentConstants.STATUS_FULFILLED, "2026-10-01T00:00:00Z");
    PlanTransaction legacy = tx("UPI", "250", "2026-11-01T00:00:00Z");

    Lifetime life = AuditRules.lifetime(List.of(o), List.of(legacy));

    assertThat(life.lastPaidAt()).isEqualTo(Instant.parse("2026-11-01T00:00:00Z"));
    assertThat(life.lastPaidAmount()).isEqualByComparingTo("250");
  }

  @Test
  void upgradeKind() {
    PlanPaymentOrder o = order("100", "0", PlanPaymentConstants.STATUS_FULFILLED, "2026-11-05T00:00:00Z");
    o.setUpgradeFromPlanCode("BASIC");

    assertThat(AuditRules.kindOf(o)).isEqualTo(AuditKind.UPGRADE);
  }

  @Test
  void addOnOnlyKind() {
    PlanPaymentOrder o = order("100", "0", PlanPaymentConstants.STATUS_FULFILLED, "2026-11-05T00:00:00Z");
    o.setAddOnOnly(true);
    o.setUpgradeFromPlanCode("BASIC");

    assertThat(AuditRules.kindOf(o)).isEqualTo(AuditKind.ADD_ON_ONLY);
  }

  @Test
  void plainOrderIsPlanKind() {
    PlanPaymentOrder o = order("100", "0", PlanPaymentConstants.STATUS_FULFILLED, "2026-11-05T00:00:00Z");

    assertThat(AuditRules.kindOf(o)).isEqualTo(AuditKind.PLAN);
  }

  @Test
  void daysLeftCountsIstCalendarDays() {
    Instant now = Instant.parse("2026-12-07T18:00:00Z");
    Instant expiry = Instant.parse("2026-12-08T19:00:00Z");

    assertThat(AuditRules.daysLeft(expiry, now)).isEqualTo(2);
  }

  @Test
  void daysLeftIsNegativeAfterExpiry() {
    Instant now = Instant.parse("2026-12-07T10:00:00Z");

    assertThat(AuditRules.daysLeft(Instant.parse("2026-12-04T10:00:00Z"), now)).isEqualTo(-3);
  }

  @Test
  void missingSubscriptionIsMismatch() {
    assertThat(AuditRules.expiryMismatch(false, null, NOW)).isTrue();
    assertThat(AuditRules.expiryMismatch(false, null, null)).isTrue();
  }

  @Test
  void exactlyOneNullDateIsMismatch() {
    assertThat(AuditRules.expiryMismatch(true, null, NOW)).isTrue();
    assertThat(AuditRules.expiryMismatch(true, NOW, null)).isTrue();
  }

  @Test
  void bothDatesNullWithSubscriptionIsNotMismatch() {
    assertThat(AuditRules.expiryMismatch(true, null, null)).isFalse();
  }

  @Test
  void daysLeftIsNullWithoutExpiry() {
    assertThat(AuditRules.daysLeft(null, NOW)).isNull();
  }

  @Test
  void thirtySecondsApartIsNotMismatch() {
    assertThat(AuditRules.expiryMismatch(true, NOW, NOW.plusSeconds(30))).isFalse();
    assertThat(AuditRules.expiryMismatch(true, NOW, NOW.plusSeconds(120))).isTrue();
  }

  @Test
  void aLineForMoreThanOneYearShowsItsYears() {
    OrderLine twoYears = OrderLine.builder().name("Extra staff").quantity(1).years(2).build();
    OrderLine oneYear = OrderLine.builder().name("Extra staff").quantity(5).years(1).build();
    OrderLine plain = OrderLine.builder().name("Additional User").quantity(3).build();

    assertThat(TransactionAuditRows.itemSummary(List.of(twoYears, oneYear, plain)))
        .isEqualTo("Extra staff × 1 × 2 years, Extra staff × 5, Additional User × 3");
  }
}
