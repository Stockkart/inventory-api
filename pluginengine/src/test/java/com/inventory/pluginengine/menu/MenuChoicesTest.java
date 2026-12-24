package com.inventory.pluginengine.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MenuChoicesTest {

  @Test
  void plainPortionParsesUnchanged() {
    MenuChoices parsed = MenuChoices.parse("half");
    assertEquals("half", parsed.portion());
    assertTrue(parsed.choices().isEmpty());
    assertFalse(parsed.hasChoices());
    assertEquals("half", parsed.encode());
  }

  @Test
  void nullVariantIsNothing() {
    MenuChoices parsed = MenuChoices.parse(null);
    assertNull(parsed.portion());
    assertTrue(parsed.choices().isEmpty());
    assertNull(parsed.encode());
  }

  @Test
  void choicesWithoutAPortion() {
    MenuChoices parsed = MenuChoices.parse("~crust=thin");
    assertNull(parsed.portion());
    assertEquals(List.of(new MenuChoices.Choice("crust", "thin")), parsed.choices());
    assertTrue(parsed.hasChoices());
    assertEquals("~crust=thin", parsed.encode());
  }

  @Test
  void portionAndChoicesRoundTrip() {
    String variant = "half~crust=thin~top=olives~top=paneer";
    MenuChoices parsed = MenuChoices.parse(variant);
    assertEquals("half", parsed.portion());
    assertEquals(3, parsed.choices().size());
    assertEquals(variant, parsed.encode());
  }

  @Test
  void encodeSortsByGroupThenOption() {
    MenuChoices unsorted =
        new MenuChoices(
            "half",
            List.of(
                new MenuChoices.Choice("top", "paneer"),
                new MenuChoices.Choice("top", "olives"),
                new MenuChoices.Choice("crust", "thin")));
    assertEquals("half~crust=thin~top=olives~top=paneer", unsorted.encode());
  }

  @Test
  void unsortedInputIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> MenuChoices.parse("~top=paneer~crust=thin"));
  }

  @Test
  void duplicateChoiceIsRefused() {
    assertThrows(
        IllegalArgumentException.class, () -> MenuChoices.parse("~crust=thin~crust=thin"));
  }

  @Test
  void emptyGroupOrOptionIsRefused() {
    for (String bad : List.of("~=thin", "~crust=", "~crust", "~", "half~")) {
      assertThrows(IllegalArgumentException.class, () -> MenuChoices.parse(bad), bad);
    }
  }

  @Test
  void badIdCharactersAreRefused() {
    for (String bad :
        List.of(
            "~cr ust=thin",
            "~crust=th\tin",
            "~crust=a,b",
            "~crust=a@b",
            "~crust=a=b",
            "~crust= ",
            "~ =thin")) {
      assertThrows(IllegalArgumentException.class, () -> MenuChoices.parse(bad), bad);
    }
    assertThrows(
        IllegalArgumentException.class,
        () -> new MenuChoices(null, List.of(new MenuChoices.Choice("a~b", "x"))).encode());
  }

  @Test
  void hindiPortionAndHindiOptionRoundTrip() {
    String variant = "छोटा~परत=पतली";
    assertEquals(variant, MenuChoices.parse(variant).encode());
  }

  @Test
  void hindiIdsSortByCodeUnit() {
    // Devanagari (U+0900..) sorts after Latin by code unit; the TypeScript helper uses `<`.
    MenuChoices mixed =
        new MenuChoices(
            null,
            List.of(
                new MenuChoices.Choice("top", "पनीर"), new MenuChoices.Choice("top", "paneer")));
    assertEquals("~top=paneer~top=पनीर", mixed.encode());
  }

  @Test
  void aLongIdIsAccepted() {
    String longId = "a".repeat(60);
    assertEquals("~g=" + longId, MenuChoices.parse("~g=" + longId).encode());
  }

  @Test
  void aVariantWithAnAtOrCommaIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> MenuChoices.parse("ha@lf"));
    assertThrows(IllegalArgumentException.class, () -> MenuChoices.parse("ha,lf"));
  }

  @Test
  void slugifyNeverEmitsASeparator() {
    for (String name : List.of("Qtr~", "a=b", "a@b", "छोटा, बड़ा", "a b\tc", "x,y")) {
      String id = MenuRates.slugify(name);
      assertFalse(id.isBlank(), name);
      for (char c : id.toCharArray()) {
        assertFalse("~=@,".indexOf(c) >= 0 || Character.isWhitespace(c), name + " -> " + id);
      }
    }
  }
}
