package com.inventory.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ShopSlugTest {

  @Test
  void turnsANameIntoLowercaseWordsJoinedByHyphens() {
    assertEquals("cafe-shop-shlok", ShopSlug.of("cafe shop shlok"));
    assertEquals("malai-chaap-wale", ShopSlug.of("  MALAI  CHAAP   WALE! "));
    assertEquals("brew-co-2", ShopSlug.of("Brew & Co. #2"));
  }

  @Test
  void dropsAccents() {
    assertEquals("cafe-creme", ShopSlug.of("Café Crème"));
  }

  @Test
  void isEmptyWhenThereIsNothingToRead() {
    assertEquals("", ShopSlug.of(null));
    assertEquals("", ShopSlug.of("   "));
    assertEquals("", ShopSlug.of("चाय की दुकान"));
  }

  @Test
  void isCutAtThirtyCharactersWithoutATrailingHyphen() {
    assertEquals(
        "the-very-long-named-cafe-of-th", ShopSlug.of("The Very Long Named Cafe Of The Old Town Market Road"));
    // the cut falls right after the hyphen: it must not be left at the end
    String slug = ShopSlug.of("a".repeat(29) + " bbb");
    assertEquals("a".repeat(29), slug);
  }
}
