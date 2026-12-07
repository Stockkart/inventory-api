package com.inventory.common.util;

import java.util.Locale;

/**
 * The one way an email that identifies someone (sign-in, invitations, join requests, admin and
 * worker accounts, referral self-checks) is stored and compared: trimmed and lower-cased with
 * {@link Locale#ROOT}, so a Turkish-locale JVM cannot turn {@code INFO@x.com} into {@code
 * ınfo@x.com}.
 *
 * <p>Not for free-text contact emails of customers and vendors, which are kept as typed.
 */
public final class Emails {

  private Emails() {}

  /**
   * @param email an email as typed, or {@code null}
   * @return the trimmed, lower-cased email, or {@code null} when there is none (null or blank)
   */
  public static String normalise(String email) {
    if (email == null || email.isBlank()) {
      return null;
    }
    return email.trim().toLowerCase(Locale.ROOT);
  }
}
