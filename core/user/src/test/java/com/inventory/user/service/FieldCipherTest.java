package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class FieldCipherTest {

  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

  private static FieldCipher cipher(String key) {
    FieldCipher c = new FieldCipher();
    c.dataKey = key;
    return c;
  }

  @Test
  void roundTripReturnsThePlainText() {
    FieldCipher c = cipher(KEY);
    assertThat(c.decrypt(c.encrypt("123412341234"))).isEqualTo("123412341234");
  }

  @Test
  void twoEncryptionsOfTheSameTextDiffer() {
    FieldCipher c = cipher(KEY);
    assertThat(c.encrypt("x")).isNotEqualTo(c.encrypt("x"));
  }

  @Test
  void tamperedCipherTextThrows() {
    FieldCipher c = cipher(KEY);
    byte[] raw = Base64.getDecoder().decode(c.encrypt("secret"));
    raw[raw.length - 1] ^= 1;
    String tampered = Base64.getEncoder().encodeToString(raw);
    assertThatThrownBy(() -> c.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void blankOrShortKeyMakesEncryptThrow() {
    assertThatThrownBy(() -> cipher("").encrypt("x"))
        .isInstanceOf(IllegalStateException.class).hasMessage("BROKER_DATA_KEY is not set");
    assertThatThrownBy(() -> cipher(Base64.getEncoder().encodeToString(new byte[16])).encrypt("x"))
        .isInstanceOf(IllegalStateException.class).hasMessage("BROKER_DATA_KEY is not set");
  }

  @Test
  void masksShowOnlyTheLastFour() {
    assertThat(FieldCipher.maskAadhaar("123412341234")).isEqualTo("XXXX-XXXX-1234");
    assertThat(FieldCipher.maskAccount("5012345566621")).isEqualTo("••••6621");
    assertThat(FieldCipher.maskAadhaar(null)).isNull();
    assertThat(FieldCipher.maskAccount(null)).isNull();
  }
}
