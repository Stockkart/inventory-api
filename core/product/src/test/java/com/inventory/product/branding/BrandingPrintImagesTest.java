package com.inventory.product.branding;

import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.jpeg;
import static com.inventory.product.branding.BrandingTestFixtures.photo;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.product.branding.BrandingChoices.Fade;
import com.inventory.product.branding.BrandingChoices.Placement;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The watermark as it is laid on a page, and the logo in black and white for a thermal roll. */
class BrandingPrintImagesTest {

  private static BufferedImage decode(BrandingImage image) throws IOException {
    return ImageIO.read(new ByteArrayInputStream(image.bytes()));
  }

  private static int strongestAlpha(BufferedImage image) {
    int strongest = 0;
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        strongest = Math.max(strongest, image.getRGB(x, y) >>> 24);
      }
    }
    return strongest;
  }

  // --- watermark ---

  @ParameterizedTest
  @CsvSource({"LIGHT, 20", "MEDIUM, 36", "STRONG, 56"})
  void aWatermarkKeeps8Or14Or22InAHundredOfItsStrength(Fade fade, int alphaOf255) throws IOException {
    byte[] solid = png(flat(400, 400, false, 0x112233));

    BrandingImage faded = BrandingPrintImages.watermark(solid, Placement.CENTER, fade);

    assertThat(faded.contentType()).isEqualTo("image/png");
    BufferedImage picture = decode(faded);
    assertThat(picture.getColorModel().hasAlpha()).isTrue();
    assertThat(strongestAlpha(picture)).isBetween(alphaOf255 - 1, alphaOf255 + 1);
    // the colour is kept; only its strength is reduced
    assertThat(picture.getRGB(200, 200) & 0xFFFFFF).isEqualTo(0x112233);
  }

  @Test
  void aCentredWatermarkKeepsItsShapeAndIsAtMost600PixelsLong() {
    BrandingImage wide = BrandingPrintImages.watermark(png(flat(1000, 500, false, 0)), Placement.CENTER, Fade.LIGHT);
    BrandingImage small = BrandingPrintImages.watermark(png(flat(300, 200, false, 0)), Placement.CENTER, Fade.LIGHT);

    assertThat(wide.width()).isEqualTo(600);
    assertThat(wide.height()).isEqualTo(300);
    // never enlarged
    assertThat(small.width()).isEqualTo(300);
    assertThat(small.height()).isEqualTo(200);
  }

  @Test
  void aDiagonalWatermarkIsTurnedThirtyDegreesRisingToTheRight() throws IOException {
    // 600 x 200 turned 30 degrees needs 600 cos30 + 200 sin30 by 600 sin30 + 200 cos30
    BrandingImage turned = BrandingPrintImages.watermark(png(flat(600, 200, false, 0)), Placement.DIAGONAL, Fade.STRONG);

    assertThat(turned.width()).isEqualTo(620);
    assertThat(turned.height()).isEqualTo(474);
    BufferedImage picture = decode(turned);
    // ink at the top right and bottom left, clear paper at the other two corners
    assertThat(picture.getRGB(540, 100) >>> 24).isGreaterThan(40);
    assertThat(picture.getRGB(80, 374) >>> 24).isGreaterThan(40);
    assertThat(picture.getRGB(30, 30) >>> 24).isZero();
    assertThat(picture.getRGB(590, 444) >>> 24).isZero();
  }

  @Test
  void aSeeThroughWatermarkStaysSeeThroughWhereItWas() throws IOException {
    // left half clear, right half solid
    BrandingImage faded = BrandingPrintImages.watermark(png(flat(400, 200, true, 0xAA0000)), Placement.CENTER, Fade.MEDIUM);

    BufferedImage picture = decode(faded);
    assertThat(picture.getRGB(50, 100) >>> 24).isZero();
    assertThat(picture.getRGB(350, 100) >>> 24).isBetween(35, 37);
  }

  @Test
  void aJpegWatermarkIsAccepted() {
    BrandingImage faded = BrandingPrintImages.watermark(jpeg(photo(800, 600, 7), 0.8f), Placement.DIAGONAL, Fade.LIGHT);

    assertThat(faded).isNotNull();
    assertThat(faded.contentType()).isEqualTo("image/png");
  }

  // --- black and white ---

  private static Set<Integer> colours(BufferedImage image) {
    Set<Integer> colours = new HashSet<>();
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        colours.add(image.getRGB(x, y) & 0xFFFFFF);
      }
    }
    return colours;
  }

  @Test
  void aThermalLogoHasOnlyBlackAndWhiteAndKeepsItsSize() throws IOException {
    BrandingImage logo = BrandingPrintImages.blackAndWhite(jpeg(photo(300, 150, 3), 0.9f));

    assertThat(logo.contentType()).isEqualTo("image/png");
    assertThat(logo.width()).isEqualTo(300);
    assertThat(logo.height()).isEqualTo(150);
    assertThat(colours(decode(logo))).containsExactlyInAnyOrder(0x000000, 0xFFFFFF);
  }

  @Test
  void seeThroughPartsOfALogoArePaperAndTheRestIsInk() throws IOException {
    // left half clear, right half dark blue
    BufferedImage logo = decode(BrandingPrintImages.blackAndWhite(png(flat(200, 100, true, 0x102060))));

    assertThat(logo.getRGB(20, 50) & 0xFFFFFF).isEqualTo(0xFFFFFF);
    assertThat(logo.getRGB(180, 50) & 0xFFFFFF).isEqualTo(0x000000);
  }

  @Test
  void aPaleLogoStillPrints() throws IOException {
    // yellow on white: lighter than mid grey, so a fixed split would lose it
    BufferedImage yellowOnWhite = flat(200, 100, false, 0xFFFFFF);
    java.awt.Graphics2D g = yellowOnWhite.createGraphics();
    g.setColor(new java.awt.Color(0xFFDC00));
    g.fillRect(50, 25, 100, 50);
    g.dispose();

    BufferedImage logo = decode(BrandingPrintImages.blackAndWhite(png(yellowOnWhite)));

    assertThat(logo.getRGB(100, 50) & 0xFFFFFF).isEqualTo(0x000000);
    assertThat(logo.getRGB(10, 10) & 0xFFFFFF).isEqualTo(0xFFFFFF);
  }

  @Test
  void bytesThatAreNotAnImageGiveNothing() {
    byte[] text = "not an image".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    assertThat(BrandingPrintImages.blackAndWhite(text)).isNull();
    assertThat(BrandingPrintImages.watermark(text, Placement.CENTER, Fade.LIGHT)).isNull();
    assertThat(BrandingPrintImages.watermark(null, Placement.CENTER, Fade.LIGHT)).isNull();
    assertThat(BrandingPrintImages.blackAndWhite(new byte[0])).isNull();
  }
}
