package com.inventory.common.util;

import java.text.Normalizer;
import java.util.Locale;

/**
 * A shop name made safe to read in a link: {@code "Cafe Shop Shlok!"} becomes
 * {@code cafe-shop-shlok}. It is only for looks, a link is found by its token, so a rename or
 * a name with no usable letters (an empty slug) changes nothing that works.
 */
public final class ShopSlug {

  static final int MAX_LENGTH = 30;

  private ShopSlug() {}

  /** Lowercase ASCII letters and digits joined by single hyphens, at most 30 characters; empty if none. */
  public static String of(String name) {
    if (name == null) {
      return "";
    }
    String ascii =
        Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    String slug = ascii.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    if (slug.length() > MAX_LENGTH) {
      slug = slug.substring(0, MAX_LENGTH).replaceAll("-+$", "");
    }
    return slug;
  }
}
