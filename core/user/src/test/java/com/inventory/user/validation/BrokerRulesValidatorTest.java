package com.inventory.user.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class BrokerRulesValidatorTest {

  private final BrokerRulesValidator v = new BrokerRulesValidator();

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static PoolRule pool(String m, String p, String t) {
    return new PoolRule(d(m), d(p), d(t));
  }

  @Test
  void marginOverHundredIsRejected() {
    assertThatThrownBy(() -> v.pool(pool("100.01", "10", "20"))).isInstanceOf(ValidationException.class)
        .hasMessage("Margin cannot be more than 100%");
  }

  @Test
  void bonusesTogetherAtHundredPass() {
    assertThat(v.pool(pool("100", "60", "40"))).isEqualTo(pool("100.00", "60.00", "40.00"));
  }

  @Test
  void bonusesTogetherOverHundredFail() {
    assertThatThrownBy(() -> v.pool(pool("100", "60", "40.01"))).hasMessage(
        "Payment and training bonus together cannot be more than 100%");
  }

  @Test
  void negativeOrMissingPoolValuesAreRejected() {
    assertThatThrownBy(() -> v.pool(pool("-1", "10", "20"))).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> v.pool(new PoolRule(null, d("1"), d("1")))).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> v.pool(null)).isInstanceOf(ValidationException.class);
  }

  @Test
  void cutsAtZeroAndHundredPassButOverFails() {
    assertThat(v.commission(new CommissionRule(d("0"), d("100"), d("50")))).isNotNull();
    assertThatThrownBy(() -> v.commission(new CommissionRule(d("0"), d("100.01"), d("50"))))
        .hasMessage("A cut must be between 0% and 100%");
    assertThatThrownBy(() -> v.commission(new CommissionRule(d("-0.01"), d("1"), d("1"))))
        .hasMessage("A cut must be between 0% and 100%");
  }

  @Test
  void sellRightsAreNormalisedAndDuplicatesRejected() {
    assertThat(v.sellRights(List.of(new SellRight(" starter ", d("12.5"))))).containsExactly(
        new SellRight("STARTER", d("12.50")));
    assertThatThrownBy(() -> v.sellRights(List.of(new SellRight("A", d("1")), new SellRight("a", d("2")))))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> v.sellRights(List.of(new SellRight("A", d("100.01")))))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void rightsWiderThanTheParentsAreRejectedWithTheParentsMax() {
    List<SellRight> parent = List.of(new SellRight("STARTER", d("30.00")));
    v.withinParent(List.of(new SellRight("STARTER", d("30.00"))), parent);
    assertThatThrownBy(() -> v.withinParent(List.of(new SellRight("GROWTH", d("5.00"))), parent))
        .hasMessage("Plan GROWTH is not in your own selling rights");
    assertThatThrownBy(() -> v.withinParent(List.of(new SellRight("STARTER", d("30.01"))), parent))
        .hasMessage("Discount for STARTER cannot be more than 30.00%");
  }
}
