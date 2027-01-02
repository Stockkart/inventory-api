package com.inventory.hr.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class StaffCardsTest {

  private static final String ID = "65f0a1b2c3d4e5f6a7b8c9d0";
  private final SecureRandom random = new SecureRandom();

  @Test
  void aPrintedCardReadsBackAsItsEmployeeAndSecret() {
    String secret = StaffCards.newSecret(random);
    assertEquals(16, secret.length());
    assertNotEquals(secret, StaffCards.newSecret(random));

    StaffCards.Scanned scanned = StaffCards.parse(" " + StaffCards.qrPayload(ID, secret) + "\n");

    assertEquals(ID, scanned.employeeId());
    assertTrue(StaffCards.matches(secret, scanned.secret()));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "hello", "https://stockkart.in/attendance/pair#ABCDEFGH",
      "https://stockkart.in/attendance/card#", "https://stockkart.in/attendance/card#x.y",
      "https://evil.example/attendance/card#65f0a1b2c3d4e5f6a7b8c9d0.ABCDEFGHABCDEFGH"})
  void anyOtherQrIsNotACard(String text) {
    assertNull(StaffCards.parse(text));
  }

  @Test
  void noCardOrAnOldSecretNeverMatches() {
    assertFalse(StaffCards.matches(null, "ABCDEFGHABCDEFGH"));
    assertFalse(StaffCards.matches("ABCDEFGHABCDEFGH", "ABCDEFGHABCDEFGJ"));
  }
}
