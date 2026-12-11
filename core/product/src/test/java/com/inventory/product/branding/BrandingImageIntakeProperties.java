// Feature: invoice-branding, Property 1: A stored image never exceeds its kind's size cap or box
package com.inventory.product.branding;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Property 1: for any accepted upload and any kind, the stored image is within the kind's size cap
 * and box, is never larger than the upload in pixels, and decodes again at the reported size.
 *
 * <p>Uploads are PNG or JPEG, with or without see-through pixels, as a flat colour, a photo-like
 * ramp or pure noise (the worst case for the size cap). Photos and noise are kept small enough for
 * the upload to stay under the 2 MB input limit; flat pictures go up to 1600 pixels a side.
 *
 * <p>No {@code tries} is set, so {@code -Djqwik.tries.default=2000} applies.
 */
class BrandingImageIntakeProperties {

  private static final int PHOTO_MAX_SIDE = 600;
  private static final int NOISE_MAX_SIDE = 400;

  private final BrandingImageIntake intake = new BrandingImageIntake();

  enum Content {
    FLAT,
    PHOTO,
    NOISE
  }

  @Property
  void theStoredImageNeverExceedsTheCapOrTheBox(
      @ForAll BrandingKind kind,
      @ForAll Content content,
      @ForAll @IntRange(min = 1, max = 1600) int width,
      @ForAll @IntRange(min = 1, max = 1600) int height,
      @ForAll boolean seeThrough,
      @ForAll boolean asJpeg,
      @ForAll long seed) {
    boolean alpha = seeThrough && !asJpeg; // JPEG has no alpha channel
    BufferedImage source =
        switch (content) {
          case FLAT -> BrandingTestFixtures.flat(width, height, alpha, (int) (seed & 0xFFFFFF));
          case PHOTO -> BrandingTestFixtures.photo(
              Math.min(width, PHOTO_MAX_SIDE), Math.min(height, PHOTO_MAX_SIDE), seed);
          case NOISE -> BrandingTestFixtures.noise(
              Math.min(width, NOISE_MAX_SIDE), Math.min(height, NOISE_MAX_SIDE), alpha, seed);
        };
    boolean clearPixels = alpha && content == Content.FLAT && width >= 2;
    byte[] upload =
        asJpeg ? BrandingTestFixtures.jpeg(source, 0.8f) : BrandingTestFixtures.png(source);
    if (upload.length > BrandingImageIntake.MAX_INPUT_BYTES) {
      return; // over the input limit: refused, covered by BrandingImageIntakeTest
    }

    BrandingImage out = intake.process(upload, kind);

    assertThat(out.bytes().length).isLessThanOrEqualTo(kind.maxBytes);
    assertThat(out.width()).isBetween(1, Math.min(kind.maxWidth, source.getWidth()));
    assertThat(out.height()).isBetween(1, Math.min(kind.maxHeight, source.getHeight()));
    assertThat(out.contentType()).isIn(BrandingImageIntake.PNG, BrandingImageIntake.JPEG);
    BufferedImage decoded = BrandingTestFixtures.decode(out.bytes());
    assertThat(decoded.getWidth()).isEqualTo(out.width());
    assertThat(decoded.getHeight()).isEqualTo(out.height());
    if (clearPixels) {
      assertThat(out.contentType()).isEqualTo(BrandingImageIntake.PNG);
      assertThat(decoded.getColorModel().hasAlpha()).isTrue();
    }
  }
}
