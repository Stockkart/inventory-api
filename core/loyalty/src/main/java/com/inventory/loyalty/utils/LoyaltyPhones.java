package com.inventory.loyalty.utils;

import com.inventory.common.util.PhoneNumbers;
import java.util.Optional;

/** Phones are compared as 10 digits, after removing spaces, dashes and a leading +91, 91 or 0. */
public final class LoyaltyPhones {

  private LoyaltyPhones() {}

  public static Optional<String> normalise(String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    String typed = raw.replaceAll("[\\s-]", "");
    return PhoneNumbers.normalise(typed.startsWith("0") ? typed.substring(1) : typed);
  }
}
