package com.inventory.notifications.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.notifications.api.EmailSender;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Each sender has its own Resend key and from address; SIGNUP_OTP falls back to DEFAULT. */
class ResendEmailAdapterSendersTest {

  private static ResendEmailAdapter adapter(String otpKey) {
    ResendEmailAdapter a = new ResendEmailAdapter();
    ReflectionTestUtils.setField(a, "apiKey", "re_default");
    ReflectionTestUtils.setField(a, "fromEmail", "default@x.in");
    ReflectionTestUtils.setField(a, "fromName", "Default");
    ReflectionTestUtils.setField(a, "signupOtpApiKey", otpKey);
    ReflectionTestUtils.setField(a, "signupOtpFromEmail", "otp@x.in");
    ReflectionTestUtils.setField(a, "signupOtpFromName", "Otp");
    a.init();
    return a;
  }

  @Test
  void signupOtpWithoutOwnKeyUsesDefault() {
    ResendEmailAdapter a = adapter("");
    assertTrue(a.has(EmailSender.SIGNUP_OTP));
    assertEquals(a.fromFor(EmailSender.DEFAULT), a.fromFor(EmailSender.SIGNUP_OTP));
    assertFalse(a.has(EmailSender.LOGIN_ALERT));
  }

  @Test
  void signupOtpWithOwnKeyIsSeparate() {
    ResendEmailAdapter a = adapter("re_otp");
    assertEquals("Otp <otp@x.in>", a.fromFor(EmailSender.SIGNUP_OTP));
    assertEquals("Default <default@x.in>", a.fromFor(EmailSender.DEFAULT));
  }

  @Test
  void nullSenderMeansDefault() {
    ResendEmailAdapter a = adapter("");
    assertEquals(a.fromFor(EmailSender.DEFAULT), a.fromFor(null));
    assertTrue(a.has(null));
  }

  @Test
  void keyWithBlankFromGetsNoRoute() {
    ResendEmailAdapter a = new ResendEmailAdapter();
    ReflectionTestUtils.setField(a, "apiKey", "re_default");
    ReflectionTestUtils.setField(a, "fromEmail", "default@x.in");
    ReflectionTestUtils.setField(a, "fromName", "Default");
    ReflectionTestUtils.setField(a, "signupOtpApiKey", "re_otp");
    ReflectionTestUtils.setField(a, "loginAlertApiKey", "re_login");
    ReflectionTestUtils.setField(a, "brokerApiKey", "re_broker");
    a.init();
    assertFalse(a.has(EmailSender.LOGIN_ALERT));
    assertFalse(a.has(EmailSender.BROKER));
    assertTrue(a.has(EmailSender.SIGNUP_OTP));
    assertEquals(a.fromFor(EmailSender.DEFAULT), a.fromFor(EmailSender.SIGNUP_OTP));
  }

  @Test
  void senderWithoutOwnNameUsesMainName() {
    ResendEmailAdapter a = new ResendEmailAdapter();
    ReflectionTestUtils.setField(a, "apiKey", "re_default");
    ReflectionTestUtils.setField(a, "fromEmail", "default@x.in");
    ReflectionTestUtils.setField(a, "fromName", "Stock Kart");
    ReflectionTestUtils.setField(a, "signupOtpApiKey", "re_otp");
    ReflectionTestUtils.setField(a, "signupOtpFromEmail", "otp@x.in");
    ReflectionTestUtils.setField(a, "signupOtpFromName", "");
    ReflectionTestUtils.setField(a, "brokerApiKey", "re_broker");
    ReflectionTestUtils.setField(a, "brokerFromEmail", "broker@x.in");
    a.init();
    assertEquals("Stock Kart <otp@x.in>", a.fromFor(EmailSender.SIGNUP_OTP));
    assertEquals("Stock Kart <broker@x.in>", a.fromFor(EmailSender.BROKER));
  }

  @Test
  void blankNamesGiveBareAddress() {
    ResendEmailAdapter a = new ResendEmailAdapter();
    ReflectionTestUtils.setField(a, "apiKey", "re_default");
    ReflectionTestUtils.setField(a, "fromEmail", "default@x.in");
    ReflectionTestUtils.setField(a, "fromName", "");
    a.init();
    assertEquals("default@x.in", a.fromFor(EmailSender.DEFAULT));
  }

  @Test
  void brokerWithoutKeyAbsent() {
    assertFalse(adapter("re_otp").has(EmailSender.BROKER));
  }

  @Test
  void customerOtpWithoutOwnKeyUsesDefault() {
    ResendEmailAdapter a = adapter("");
    assertEquals(a.fromFor(EmailSender.DEFAULT), a.fromFor(EmailSender.CUSTOMER_OTP));
  }
}
