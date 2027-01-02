package com.inventory.hr.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The QR on a staff member's printed card: {@code
 * https://stockkart.in/attendance/card#<employeeId>.<secret>}. The id finds the employee by {@code
 * _id}; the 16-character secret (80 bits) proves the card is the current one. Everything follows
 * {@code #}, so a phone camera that opens the link never sends it to the website, and the card
 * holds no name or phone number.
 */
public final class StaffCards {

  static final String QR_PREFIX = "https://stockkart.in/attendance/card#";

  private static final Pattern PAYLOAD = Pattern.compile(
      Pattern.quote(QR_PREFIX) + "([0-9a-f]{24})\\.([" + PairingCodes.ALPHABET + "]{16})");

  /** What a scanned QR says; {@code secret} is not checked yet. */
  public record Scanned(String employeeId, String secret) {}

  private StaffCards() {}

  /** A fresh secret: two pairing codes' worth of random characters. */
  public static String newSecret(SecureRandom random) {
    return PairingCodes.generate(random) + PairingCodes.generate(random);
  }

  public static String qrPayload(String employeeId, String secret) {
    return QR_PREFIX + employeeId + "." + secret;
  }

  /** The scanned text read as a staff card; null when it is any other QR. */
  public static Scanned parse(String text) {
    if (text == null) {
      return null;
    }
    Matcher m = PAYLOAD.matcher(text.trim());
    return m.matches() ? new Scanned(m.group(1), m.group(2)) : null;
  }

  /** Constant-time comparison; false when no card was ever made. */
  public static boolean matches(String stored, String scanned) {
    return stored != null && scanned != null && MessageDigest.isEqual(
        stored.getBytes(StandardCharsets.UTF_8), scanned.getBytes(StandardCharsets.UTF_8));
  }
}
