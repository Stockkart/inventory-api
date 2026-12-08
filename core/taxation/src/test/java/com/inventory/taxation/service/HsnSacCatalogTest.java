package com.inventory.taxation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class HsnSacCatalogTest {

  private final HsnSacCatalog catalog = new HsnSacCatalog(Map.of(
      "3004", "MEDICAMENTS …",
      "300490", "OTHER :",
      "30049011", "OF AYURVEDIC SYSTEM",
      "99", "All Services"));

  @Test
  void exactEightDigitMatch() {
    assertEquals("OF AYURVEDIC SYSTEM", catalog.descriptionFor("30049011").orElseThrow());
  }

  @Test
  void fallsBackToSixThenFour() {
    assertEquals("OTHER :", catalog.descriptionFor("30049099").orElseThrow());
    HsnSacCatalog headingOnly = new HsnSacCatalog(Map.of("3004", "MEDICAMENTS …"));
    assertEquals("MEDICAMENTS …", headingOnly.descriptionFor("30049011").orElseThrow());
  }

  @Test
  void ignoresPunctuationAndBlankUnknown() {
    assertEquals("OF AYURVEDIC SYSTEM", catalog.descriptionFor("3004 9011").orElseThrow());
    assertEquals(Optional.empty(), catalog.descriptionFor("0"));
    assertEquals(Optional.empty(), catalog.descriptionFor(""));
    assertEquals(Optional.empty(), catalog.descriptionFor("88888888"));
  }

  @Test
  void onlyAnExactEntryIsKnownNeverItsParent() {
    assertTrue(catalog.isKnown("30049011"));
    assertTrue(catalog.isKnown("3004"));
    assertTrue(catalog.isKnown("300490"));
    assertFalse(catalog.isKnown("30049099"));
    assertEquals(Optional.empty(), catalog.exactDescriptionFor("30049099"));
    assertEquals("OF AYURVEDIC SYSTEM", catalog.exactDescriptionFor("30049011").orElseThrow());
  }

  @Test
  void aCodeOfTheWrongShapeIsNeverKnownEvenWhenTheListHasIt() {
    HsnSacCatalog withJunk = new HsnSacCatalog(Map.of("13004", "junk", "1300490", "junk", "99", "x"));
    assertFalse(withJunk.isKnown("13004"));
    assertFalse(withJunk.isKnown("1300490"));
    assertFalse(withJunk.isKnown("99"));
    assertFalse(catalog.isKnown("3004.90.11"));
    assertFalse(catalog.isKnown("3004 9011"));
    assertFalse(catalog.isKnown(" 3004"));
    assertFalse(catalog.isKnown(""));
    assertFalse(catalog.isKnown(null));
    assertEquals(Optional.empty(), withJunk.exactDescriptionFor("13004"));
  }

  @Test
  void theShippedListKnowsRealTariffLinesAndNotThePortalRejectedOne() {
    HsnSacCatalog shipped = new HsnSacCatalog(new ObjectMapper(), new DefaultResourceLoader());
    assertFalse(shipped.isKnown("30049009"));
    assertTrue(shipped.isKnown("30049099"));
    assertTrue(shipped.isKnown("30049084"));
    assertTrue(shipped.isKnown("3004"));
    assertTrue(shipped.isKnown("61033300"));
    assertFalse(shipped.isKnown("30559"));
    assertFalse(shipped.isKnown("3074330"));
    assertFalse(shipped.isKnown("30"));
  }
}
