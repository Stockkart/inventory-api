package com.inventory.product.branding;

import java.util.Optional;

/**
 * The three images a shop may put on its bills, with the box each is shrunk to fit and the
 * largest stored size.
 */
public enum BrandingKind {
  LOGO("logo", 600, 300, 100 * 1024),
  SIGNATURE("signature", 500, 200, 50 * 1024),
  WATERMARK("watermark", 1000, 1000, 100 * 1024);

  /** Lower-case name used in the URL and in the object key. */
  public final String key;
  /** Widest stored image, in pixels. */
  public final int maxWidth;
  /** Tallest stored image, in pixels. */
  public final int maxHeight;
  /** Largest stored image, in bytes. */
  public final int maxBytes;

  BrandingKind(String key, int maxWidth, int maxHeight, int maxBytes) {
    this.key = key;
    this.maxWidth = maxWidth;
    this.maxHeight = maxHeight;
    this.maxBytes = maxBytes;
  }

  /** The kind for a URL segment ({@code logo}, {@code signature}, {@code watermark}); empty for anything else. */
  public static Optional<BrandingKind> fromKey(String value) {
    for (BrandingKind kind : values()) {
      if (kind.key.equals(value)) {
        return Optional.of(kind);
      }
    }
    return Optional.empty();
  }
}
