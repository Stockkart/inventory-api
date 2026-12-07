package com.inventory.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The one way an email identity is stored and compared. */
class EmailsTest {

  private final Locale original = Locale.getDefault();

  @AfterEach
  void restoreLocale() {
    Locale.setDefault(original);
  }

  @Test
  void nullAndBlankHaveNoEmail() {
    assertNull(Emails.normalise(null));
    assertNull(Emails.normalise(""));
    assertNull(Emails.normalise("   "));
  }

  @Test
  void trimsAndLowerCases() {
    assertEquals("info@shop.com", Emails.normalise("  INFO@Shop.COM "));
  }

  @Test
  void aTurkishDefaultLocaleDoesNotTurnIIntoDotlessI() {
    Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    assertEquals("info@x.com", Emails.normalise("INFO@X.COM"));
  }
}
