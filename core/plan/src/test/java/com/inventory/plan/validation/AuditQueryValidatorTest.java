package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.service.audit.AuditKind;
import com.inventory.plan.service.audit.ShopAuditQuery;
import com.inventory.plan.service.audit.ShopAuditSort;
import com.inventory.plan.service.audit.ShopDisplayStatus;
import com.inventory.plan.service.audit.TransactionAuditQuery;
import com.inventory.plan.service.audit.TransactionDateBy;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AuditQueryValidatorTest {

  private final AuditQueryValidator validator = new AuditQueryValidator();

  private ShopAuditQuery shops(String status, Integer expiring, String sort, Integer page, Integer size) {
    return validator.shops(null, status, expiring, null, null, null, sort, page, size);
  }

  @Test
  void defaultsApply() {
    ShopAuditQuery q = shops(null, null, null, null, null);

    assertThat(q.page()).isZero();
    assertThat(q.size()).isEqualTo(25);
    assertThat(q.sort()).isEqualTo(ShopAuditSort.EXPIRES_AT);
    assertThat(q.includeInactive()).isFalse();
  }

  @Test
  void pageSizeAbove100IsRejected() {
    assertThatThrownBy(() -> shops(null, null, null, null, 101)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> shops(null, null, null, null, 0)).isInstanceOf(ValidationException.class);
    assertThat(shops(null, null, null, null, 100).size()).isEqualTo(100);
  }

  @Test
  void negativePageIsRejected() {
    assertThatThrownBy(() -> shops(null, null, null, -1, null)).isInstanceOf(ValidationException.class);
  }

  @Test
  void unknownStatusIsRejected() {
    assertThatThrownBy(() -> shops("EXPIRED", null, null, null, null)).isInstanceOf(ValidationException.class);
    assertThat(shops("plan_expired", null, null, null, null).status()).isEqualTo(ShopDisplayStatus.PLAN_EXPIRED);
  }

  @Test
  void unknownSortIsRejected() {
    assertThatThrownBy(() -> shops(null, null, "wallet", null, null)).isInstanceOf(ValidationException.class);
    assertThat(shops(null, null, "lastPaidAt", null, null).sort()).isEqualTo(ShopAuditSort.LAST_PAID_AT);
    assertThat(shops(null, null, "name", null, null).sort()).isEqualTo(ShopAuditSort.NAME);
  }

  @Test
  void expiringWithinDaysMustBeBetween1And366() {
    assertThatThrownBy(() -> shops(null, 0, null, null, null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> shops(null, 367, null, null, null)).isInstanceOf(ValidationException.class);
    assertThat(shops(null, 366, null, null, null).expiringWithinDays()).isEqualTo(366);
  }

  // ---- transactions --------------------------------------------------------------------------

  private static final LocalDate TODAY = LocalDate.parse("2026-12-07");

  private TransactionAuditQuery tx(String dateBy, LocalDate from, LocalDate to, String status, String shopId,
      String kind) {
    return validator.transactions(dateBy, from, to, status, null, shopId, kind, null, null, null, TODAY);
  }

  @Test
  void transactionsDefaultToPaidAndTheLast30IstDays() {
    TransactionAuditQuery q = tx(null, null, null, null, null, null);

    assertThat(q.dateBy()).isEqualTo(TransactionDateBy.PAID);
    assertThat(q.from()).isEqualTo(LocalDate.parse("2026-11-08"));
    assertThat(q.to()).isEqualTo(TODAY);
    assertThat(q.rangeStart()).isEqualTo(Instant.parse("2026-11-07T18:30:00Z"));
    assertThat(q.rangeEnd()).isEqualTo(Instant.parse("2026-12-07T18:30:00Z"));
    assertThat(q.page()).isZero();
    assertThat(q.size()).isEqualTo(25);
  }

  @Test
  void transactionsOnlyFromRunsToToday() {
    TransactionAuditQuery q = tx(null, LocalDate.parse("2026-10-01"), null, null, null, null);

    assertThat(q.from()).isEqualTo(LocalDate.parse("2026-10-01"));
    assertThat(q.to()).isEqualTo(TODAY);
  }

  @Test
  void transactionsShopWithoutDatesHasNoWindow() {
    TransactionAuditQuery q = tx("created", null, null, null, " s1 ", null);

    assertThat(q.windowed()).isFalse();
    assertThat(q.shopId()).isEqualTo("s1");
    assertThat(q.dateBy()).isEqualTo(TransactionDateBy.CREATED);
    assertThat(tx(null, LocalDate.parse("2026-10-01"), null, null, "s1", null).windowed()).isTrue();
  }

  @Test
  void transactionsRangeIsAtMost366DaysAndOrdered() {
    assertThatThrownBy(() -> tx(null, LocalDate.parse("2025-01-01"), LocalDate.parse("2026-01-02"), null, null,
        null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> tx(null, LocalDate.parse("2026-11-02"), LocalDate.parse("2026-11-01"), null, null,
        null)).isInstanceOf(ValidationException.class);
    assertThat(tx(null, LocalDate.parse("2025-01-01"), LocalDate.parse("2026-01-01"), null, null, null).to())
        .isEqualTo(LocalDate.parse("2026-01-01"));
  }

  @Test
  void transactionsRejectUnknownDateByStatusAndKind() {
    assertThatThrownBy(() -> tx("refunded", null, null, null, null, null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> tx(null, null, null, "TRIAL", null, null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> tx(null, null, null, null, null, "REFUND")).isInstanceOf(ValidationException.class);
    assertThat(tx(null, null, null, "refunded", null, null).status()).isEqualTo("REFUNDED");
    assertThat(tx(null, null, null, null, null, "grant").kind()).isEqualTo(AuditKind.GRANT);
  }

  @Test
  void transactionsPagingFollowsTheShopRules() {
    assertThatThrownBy(() -> validator.transactions(null, null, null, null, null, null, null, null, null, 101,
        TODAY)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> validator.transactions(null, null, null, null, null, null, null, null, -1, null,
        TODAY)).isInstanceOf(ValidationException.class);
  }
}
