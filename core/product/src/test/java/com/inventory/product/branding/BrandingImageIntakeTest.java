package com.inventory.product.branding;

import static com.inventory.product.branding.BrandingTestFixtures.decode;
import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.jpeg;
import static com.inventory.product.branding.BrandingTestFixtures.noise;
import static com.inventory.product.branding.BrandingTestFixtures.photo;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class BrandingImageIntakeTest {

  private final BrandingImageIntake intake = new BrandingImageIntake();

  @Test
  void aLargeNoisyPhotoEndsUnderTheCapAndInsideTheBox() {
    byte[] upload = jpeg(photo(1600, 1200, 1L), 0.8f);
    assertThat(upload.length).isLessThanOrEqualTo(BrandingImageIntake.MAX_INPUT_BYTES);

    for (BrandingKind kind : BrandingKind.values()) {
      BrandingImage out = intake.process(upload, kind);

      assertThat(out.bytes().length).as(kind + " bytes").isLessThanOrEqualTo(kind.maxBytes);
      assertThat(out.width()).as(kind + " width").isLessThanOrEqualTo(kind.maxWidth);
      assertThat(out.height()).as(kind + " height").isLessThanOrEqualTo(kind.maxHeight);
      // 4:3 is kept
      assertThat((double) out.width() / out.height()).isCloseTo(4.0 / 3.0, within(0.02));
    }
  }

  @Test
  void aPictureThatFitsTheCapIsShrunkToTheBoxAndNoFurther() {
    BrandingImage out = intake.process(png(flat(1200, 400, false, 0x2255AA)), BrandingKind.LOGO);

    assertThat(out.width()).isEqualTo(600);
    assertThat(out.height()).isEqualTo(200);
  }

  @Test
  void aSmallImageIsNotUpscaled() {
    BrandingImage out = intake.process(png(flat(120, 40, false, 0x336699)), BrandingKind.LOGO);

    assertThat(out.width()).isEqualTo(120);
    assertThat(out.height()).isEqualTo(40);
  }

  @Test
  void transparencyIsKeptAndWrittenAsPng() {
    BrandingImage out = intake.process(png(flat(800, 400, true, 0xCC0000)), BrandingKind.LOGO);

    assertThat(out.contentType()).isEqualTo(BrandingImageIntake.PNG);
    BufferedImage image = decode(out.bytes());
    assertThat(image.getColorModel().hasAlpha()).isTrue();
    assertThat(image.getRGB(10, image.getHeight() / 2) >>> 24).as("left half is clear").isZero();
    assertThat(image.getRGB(image.getWidth() - 10, image.getHeight() / 2))
        .as("right half is solid red")
        .isEqualTo(0xFFCC0000);
  }

  @Test
  void aNoisySeeThroughImageIsSteppedDownUntilItFitsAsPng() {
    BrandingImage out = intake.process(png(noise(400, 160, true, 7L)), BrandingKind.SIGNATURE);

    assertThat(out.contentType()).isEqualTo(BrandingImageIntake.PNG);
    assertThat(out.bytes().length).isLessThanOrEqualTo(BrandingKind.SIGNATURE.maxBytes);
    assertThat(out.width()).isLessThan(400);
    assertThat(decode(out.bytes()).getColorModel().hasAlpha()).isTrue();
  }

  @Test
  void anAlphaChannelWithOnlySolidPixelsMayBecomeAJpeg() {
    BufferedImage solid = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
    solid.getGraphics().drawImage(photo(800, 600, 3L), 0, 0, null);
    assertThat(solid.getColorModel().hasAlpha()).isTrue();

    BrandingImage out = intake.process(png(solid), BrandingKind.WATERMARK);

    assertThat(out.contentType()).isEqualTo(BrandingImageIntake.JPEG);
    assertThat(out.bytes().length).isLessThanOrEqualTo(BrandingKind.WATERMARK.maxBytes);
  }

  @Test
  void theSmallerOfPngAndJpegIsKept() {
    BrandingImage flatLogo = intake.process(jpeg(flat(600, 300, false, 0x118833), 0.9f), BrandingKind.LOGO);
    BrandingImage photoLogo = intake.process(png(photo(600, 300, 5L)), BrandingKind.LOGO);

    assertThat(flatLogo.contentType()).isEqualTo(BrandingImageIntake.PNG);
    assertThat(photoLogo.contentType()).isEqualTo(BrandingImageIntake.JPEG);
  }

  @Test
  void theOutputDecodesAgainAtTheReportedSize() {
    for (byte[] upload :
        new byte[][] {png(photo(900, 700, 2L)), jpeg(photo(900, 700, 2L), 0.9f), png(noise(300, 300, true, 2L))}) {
      BrandingImage out = intake.process(upload, BrandingKind.WATERMARK);

      BufferedImage image = decode(out.bytes());
      assertThat(image).isNotNull();
      assertThat(image.getWidth()).isEqualTo(out.width());
      assertThat(image.getHeight()).isEqualTo(out.height());
      assertThat(out.contentType()).isIn(BrandingImageIntake.PNG, BrandingImageIntake.JPEG);
      // what comes out is again acceptable input
      assertThat(intake.process(out.bytes(), BrandingKind.WATERMARK).bytes().length)
          .isLessThanOrEqualTo(BrandingKind.WATERMARK.maxBytes);
    }
  }

  @Test
  void theContentTypeMatchesTheBytesWritten() {
    BrandingImage png = intake.process(png(flat(200, 100, true, 0x000000)), BrandingKind.SIGNATURE);
    BrandingImage jpg = intake.process(png(photo(500, 200, 9L)), BrandingKind.SIGNATURE);

    assertThat(Arrays.copyOf(png.bytes(), 4)).containsExactly(0x89, 'P', 'N', 'G');
    assertThat(jpg.contentType()).isEqualTo(BrandingImageIntake.JPEG);
    assertThat(Arrays.copyOf(jpg.bytes(), 3)).containsExactly(0xFF, 0xD8, 0xFF);
  }

  @Test
  void bytesAppendedAfterAValidPngAreGone() throws Exception {
    String marker = "<script>alert('appended-payload')</script>";
    ByteArrayOutputStream upload = new ByteArrayOutputStream();
    upload.write(png(flat(300, 150, false, 0x224466)));
    upload.write(marker.getBytes(StandardCharsets.ISO_8859_1));

    BrandingImage out = intake.process(upload.toByteArray(), BrandingKind.LOGO);

    assertThat(new String(upload.toByteArray(), StandardCharsets.ISO_8859_1)).contains(marker);
    assertThat(new String(out.bytes(), StandardCharsets.ISO_8859_1))
        .doesNotContain(marker)
        .doesNotContain("appended-payload");
    assertThat(decode(out.bytes()).getWidth()).isEqualTo(300);
  }

  @Test
  void svgTextIsRefused() {
    byte[] svg =
        "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><script>alert(1)</script></svg>"
            .getBytes(StandardCharsets.UTF_8);

    assertRefused(svg, "PNG or JPEG");
  }

  @Test
  void randomBytesAreRefused() {
    byte[] random = new byte[4096];
    new Random(11L).nextBytes(random);
    random[0] = 0x55; // never a known image signature

    assertRefused(random, "PNG or JPEG");
  }

  @Test
  void aGifIsRefusedEvenThoughItIsAnImage() throws Exception {
    ByteArrayOutputStream gif = new ByteArrayOutputStream();
    javax.imageio.ImageIO.write(flat(20, 20, false, 0x00FF00), "gif", gif);

    assertRefused(gif.toByteArray(), "PNG or JPEG");
  }

  @Test
  void aPngHeaderWithGarbageIsRefused() {
    byte[] bytes = new byte[2048];
    new Random(13L).nextBytes(bytes);
    byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    System.arraycopy(signature, 0, bytes, 0, signature.length);

    assertRefused(bytes, "could not be read");
  }

  @Test
  void aTruncatedPngIsRefused() {
    byte[] whole = png(photo(400, 300, 4L));

    assertRefused(Arrays.copyOf(whole, whole.length / 2), "could not be read");
  }

  @Test
  void anEmptyUploadIsRefused() {
    assertRefused(new byte[0], "Choose an image");
    assertRefused(null, "Choose an image");
  }

  @Test
  void anUploadOverTwoMegabytesIsRefusedBeforeItIsRead() {
    byte[] big = new byte[BrandingImageIntake.MAX_INPUT_BYTES + 1];

    assertRefused(big, "2 MB");
  }

  @Test
  void anImageWiderThan4000PixelsIsRefused() {
    assertRefused(png(flat(5000, 10, false, 0xFFFFFF)), "4000 pixels");
    assertRefused(png(flat(10, 4001, false, 0xFFFFFF)), "4000 pixels");
  }

  @Test
  void a4000PixelImageIsAccepted() {
    BrandingImage out = intake.process(png(flat(4000, 2000, false, 0x102030)), BrandingKind.LOGO);

    assertThat(out.width()).isEqualTo(600);
    assertThat(out.height()).isEqualTo(300);
  }

  @Test
  void aKindIsRequired() {
    assertThatThrownBy(() -> intake.process(png(flat(10, 10, false, 0)), (BrandingKind) null))
        .isInstanceOf(ValidationException.class);
  }

  private void assertRefused(byte[] upload, String messagePart) {
    for (BrandingKind kind : BrandingKind.values()) {
      assertThatThrownBy(() -> intake.process(upload, kind))
          .as(kind.name())
          .isInstanceOf(ValidationException.class)
          .hasMessageContaining(messagePart);
    }
  }

  private static org.assertj.core.data.Offset<Double> within(double value) {
    return org.assertj.core.data.Offset.offset(value);
  }

  @Test
  void aBoxShrinksLikeItsKind() {
    byte[] upload = jpeg(photo(1600, 1200, 3L), 0.8f);

    BrandingImage byKind = intake.process(upload, BrandingKind.LOGO);
    BrandingImage byBox =
        intake.process(
            upload,
            new ImageBox(BrandingKind.LOGO.maxWidth, BrandingKind.LOGO.maxHeight, BrandingKind.LOGO.maxBytes));

    assertThat(byBox.width()).isEqualTo(byKind.width());
    assertThat(byBox.height()).isEqualTo(byKind.height());
    assertThat(byBox.bytes()).isEqualTo(byKind.bytes());
  }

  @Test
  void brandingKindsDoNotIncludeDishPhoto() {
    assertThat(BrandingKind.fromKey("dish-photo")).isEmpty();
  }
}
