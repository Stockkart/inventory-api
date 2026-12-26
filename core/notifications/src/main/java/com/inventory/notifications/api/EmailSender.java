package com.inventory.notifications.api;

/** Which Resend account and from address an email goes out with. */
public enum EmailSender {
  DEFAULT, SIGNUP_OTP, LOGIN_ALERT, BROKER, CUSTOMER_OTP
}
