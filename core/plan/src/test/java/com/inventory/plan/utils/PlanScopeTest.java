package com.inventory.plan.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlanScopeTest {

  @Test
  void anItemWithoutAVerticalIsForEveryVerticalExceptHr() {
    assertThat(PlanScope.matches(null, "medical")).isTrue();
    assertThat(PlanScope.matches(null, null)).isTrue();
    assertThat(PlanScope.matches(" ", "medical")).isTrue();
    assertThat(PlanScope.matches(null, "hr")).isFalse();
  }

  @Test
  void anItemWithAVerticalIsOnlyForThatVertical() {
    assertThat(PlanScope.matches("hr", "HR")).isTrue();
    assertThat(PlanScope.matches("hr", "cafe")).isFalse();
    assertThat(PlanScope.matches("hr", null)).isFalse();
  }
}
