package com.inventory.product.service.vertical;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.product.service.vertical.RecipeSuggestions.Window;
import org.junit.jupiter.api.Test;

class RecipeSuggestionsTest {

  /** Opening 1000, closing 500, nothing else moved: 500 really used. */
  private static Window window(long expected, long plates) {
    return new Window(1000, 500, 0, 0, 0, 0, 0, expected, plates);
  }

  @Test
  void realUseIsOpeningPlusReceivedMinusEverythingElse() {
    // 1000 + 2000 received - 800 closing - 100 thrown away - 300 sold directly = 1800
    Window w = new Window(1000, 800, 2000, 100, 300, 0, 0, 1800, 30);
    assertThat(w.real()).isEqualTo(1800);
    assertThat(RecipeSuggestions.ratio(w)).isEqualTo(1.0);
  }

  @Test
  void correctionsAddAndVendorReturnsSubtract() {
    Window w = new Window(1000, 500, 0, 0, 0, 200, 50, 100, 30);
    assertThat(w.real()).isEqualTo(350); // 1000 + 50 - 500 - 200
  }

  @Test
  void expectedIncludesShortfall() {
    // recipes asked for 1000 (deducted + shortfall); 500 really used
    assertThat(RecipeSuggestions.ratio(window(1000, 30))).isEqualTo(0.5);
  }

  @Test
  void noExpectedNoRatio() {
    assertThat(RecipeSuggestions.ratio(window(0, 30))).isNull();
    assertThat(RecipeSuggestions.worthShowing(window(0, 30))).isFalse();
  }

  @Test
  void noRealUseIsNotShown() {
    assertThat(RecipeSuggestions.worthShowing(new Window(500, 500, 0, 0, 0, 0, 0, 400, 30))).isFalse();
    assertThat(RecipeSuggestions.worthShowing(new Window(500, 600, 0, 0, 0, 0, 0, 400, 30))).isFalse();
  }

  @Test
  void under20PlatesIsNotShown() {
    assertThat(RecipeSuggestions.worthShowing(window(1000, 19))).isFalse();
    assertThat(RecipeSuggestions.worthShowing(window(1000, 20))).isTrue();
  }

  @Test
  void withinFifteenPercentIsNotShown() {
    assertThat(RecipeSuggestions.worthShowing(new Window(1150, 0, 0, 0, 0, 0, 0, 1000, 30))).isFalse(); // 1.15
    assertThat(RecipeSuggestions.worthShowing(new Window(1160, 0, 0, 0, 0, 0, 0, 1000, 30))).isTrue(); // 1.16
    assertThat(RecipeSuggestions.worthShowing(new Window(850, 0, 0, 0, 0, 0, 0, 1000, 30))).isFalse(); // 0.85
    assertThat(RecipeSuggestions.worthShowing(new Window(840, 0, 0, 0, 0, 0, 0, 1000, 30))).isTrue(); // 0.84
  }

  @Test
  void gramsAndMillilitresRoundToFive() {
    assertThat(RecipeSuggestions.suggested(200, 0.5, "GMS")).isEqualTo(100);
    assertThat(RecipeSuggestions.suggested(200, 0.61, "GMS")).isEqualTo(120); // 122 -> 120
    assertThat(RecipeSuggestions.suggested(30, 1.3, "MLT")).isEqualTo(40); // 39 -> 40
  }

  @Test
  void smallAmountsRoundToWhole() {
    assertThat(RecipeSuggestions.suggested(2, 1.6, "GMS")).isEqualTo(3);
    assertThat(RecipeSuggestions.suggested(12, 1.3, "GMS")).isEqualTo(16);
  }

  @Test
  void piecesRoundToWhole() {
    assertThat(RecipeSuggestions.suggested(25, 1.3, "PCS")).isEqualTo(33); // 32.5 -> 33
    assertThat(RecipeSuggestions.suggested(2, 1.4, "PCS")).isEqualTo(3);
  }

  @Test
  void neverBelowOne() {
    assertThat(RecipeSuggestions.suggested(1, 0.2, "PCS")).isEqualTo(1);
    assertThat(RecipeSuggestions.suggested(20, 0.05, "GMS")).isEqualTo(1);
  }

  @Test
  void noteNamesTheRecipeCount() {
    assertThat(RecipeSuggestions.sharedNote("Potato", 3))
        .isEqualTo("Potato is used in 3 recipes; the gap may come from any of them");
    assertThat(RecipeSuggestions.sharedNote("Potato", 1)).isNull();
  }
}
