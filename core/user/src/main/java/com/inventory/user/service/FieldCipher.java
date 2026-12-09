package com.inventory.user.service;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM for fields that must never be stored readable (broker Aadhaar and bank account).
 * Cipher text is base64(iv(12) || ciphertext || tag) with a fresh IV per call.
 */
@Component
public class FieldCipher {

  private static final int IV_BYTES = 12;
  private static final int TAG_BITS = 128;
  private static final SecureRandom RANDOM = new SecureRandom();

  @Value("${broker.data-key:}")
  String dataKey = "";

  public String encrypt(String plain) {
    try {
      byte[] iv = new byte[IV_BYTES];
      RANDOM.nextBytes(iv);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
      byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV_BYTES + body.length).put(iv).put(body).array());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Could not encrypt field", e);
    }
  }

  public String decrypt(String cipherText) {
    try {
      byte[] all = Base64.getDecoder().decode(cipherText);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
      return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      throw new IllegalStateException("Could not decrypt field", e);
    }
  }

  /** {@code 123412341234} becomes {@code XXXX-XXXX-1234}. */
  public static String maskAadhaar(String plain) {
    return plain == null ? null : "XXXX-XXXX-" + last4(plain);
  }

  /** {@code 5012345566621} becomes {@code ••••6621}. */
  public static String maskAccount(String plain) {
    return plain == null ? null : "••••" + last4(plain);
  }

  public static String last4(String plain) {
    return plain.length() <= 4 ? plain : plain.substring(plain.length() - 4);
  }

  private SecretKeySpec key() {
    byte[] raw;
    try {
      raw = dataKey == null || dataKey.isBlank() ? new byte[0] : Base64.getDecoder().decode(dataKey.trim());
    } catch (IllegalArgumentException e) {
      raw = new byte[0];
    }
    if (raw.length != 32) {
      throw new IllegalStateException("BROKER_DATA_KEY is not set");
    }
    return new SecretKeySpec(raw, "AES");
  }
}
