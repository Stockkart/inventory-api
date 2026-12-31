package com.inventory.plan.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class OrderLineTest {

  @Test
  void grossIsUnitPriceTimesQuantityTimesYearsAndNoYearsMeansOne() {
    OrderLine line = OrderLine.builder().unitPrice(new BigDecimal("150.00")).quantity(3).build();

    assertThat(line.gross()).isEqualTo(new BigDecimal("450.00"));
    line.setYears(2);
    assertThat(line.gross()).isEqualTo(new BigDecimal("900.00"));
  }
}
