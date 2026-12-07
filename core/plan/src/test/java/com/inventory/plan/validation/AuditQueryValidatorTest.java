package com.inventory.plan.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.service.audit.ShopAuditQuery;
import com.inventory.plan.service.audit.ShopAuditSort;
import com.inventory.plan.service.audit.ShopDisplayStatus;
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
}
