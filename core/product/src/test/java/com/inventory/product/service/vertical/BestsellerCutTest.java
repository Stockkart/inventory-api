package com.inventory.product.service.vertical;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BestsellerCutTest {

  @Test
  void tooFewSalesMarksNothing() {
    assertThat(BestsellerCut.pick(Map.of("a", 2L, "b", 1L))).isEmpty();
  }

  @Test
  void topFifthOfQualifyingItems() {
    Map<String, Long> plates = new LinkedHashMap<>();
    for (int i = 0; i < 10; i++) {
      plates.put("i" + i, 3L + i);
    }

    assertThat(BestsellerCut.pick(plates)).containsExactlyInAnyOrder("i9", "i8");
  }

  @Test
  void oneQualifyingItemIsMarked() {
    assertThat(BestsellerCut.pick(Map.of("a", 5L, "b", 2L))).containsExactly("a");
  }

  @Test
  void tiesAtTheLineAreAllIn() {
    Map<String, Long> plates = Map.of("a", 9L, "b", 9L, "c", 9L, "d", 4L, "e", 4L);

    // 5 qualify, top fifth rounds up to 1, but a, b and c are tied at the line
    assertThat(BestsellerCut.pick(plates)).containsExactlyInAnyOrder("a", "b", "c");
  }

  @Test
  void anItemBelowThreePlatesNeverCounts() {
    assertThat(BestsellerCut.pick(Map.of("a", 2L))).isEmpty();
    assertThat(BestsellerCut.pick(Map.of())).isEmpty();
  }

  @Test
  void manyDishesAllTiedAtTheMinimumMarkNothing() {
    Map<String, Long> plates = new LinkedHashMap<>();
    for (int i = 0; i < 10; i++) {
      plates.put("i" + i, 3L);
    }

    assertThat(BestsellerCut.pick(plates)).isEmpty();
  }
}
