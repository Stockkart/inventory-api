package com.inventory.product.branding;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * The two pictures a bill needs that are not the stored image as it is: the watermark, faded and
 * turned, and the logo in black and white for a thermal roll. Both are made from an image the
 * server stored itself (see {@link BrandingImageIntake}) and written as PNG.
 *
 * <p>Holds no state.
 */
public final class BrandingPrintImages {

  /** A watermark is printed faint and large, so this many pixels on its longer side is enough. */
  static final int WATERMARK_LONG_SIDE = 600;

  /** How far a diagonal watermark is turned: it rises from bottom left to top right. */
  static final double DIAGONAL_DEGREES = -30;

  private BrandingPrintImages() {}

  /** The share of full strength a watermark keeps: 8, 14 or 22 in a hundred. */
  static float strength(BrandingChoices.Fade fade) {
    return switch (fade) {
      case LIGHT -> 0.08f;
      case MEDIUM -> 0.14f;
      case STRONG -> 0.22f;
    };
  }

  /**
   * The watermark as it is laid on the page: faded, and turned when the shop chose diagonal. The
   * fading is in the picture itself, so the page needs no see-through layer.
   *
   * @param stored the stored watermark (PNG or JPEG)
   * @return a see-through PNG, or {@code null} when the bytes cannot be read as an image
   */
  public static BrandingImage watermark(
      byte[] stored, BrandingChoices.Placement placement, BrandingChoices.Fade fade) {
    BufferedImage source = read(stored);
    if (source == null) {
      return null;
    }
    double shrink =
        Math.min(1.0, (double) WATERMARK_LONG_SIDE / Math.max(source.getWidth(), source.getHeight()));
    int width = Math.max(1, (int) Math.round(source.getWidth() * shrink));
    int height = Math.max(1, (int) Math.round(source.getHeight() * shrink));
    double turn = placement == BrandingChoices.Placement.DIAGONAL ? Math.toRadians(DIAGONAL_DEGREES) : 0;
    // the box a turned picture needs
    int canvasWidth =
        (int) Math.ceil(Math.abs(width * Math.cos(turn)) + Math.abs(height * Math.sin(turn)));
    int canvasHeight =
        (int) Math.ceil(Math.abs(width * Math.sin(turn)) + Math.abs(height * Math.cos(turn)));

    BufferedImage canvas = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = canvas.createGraphics();
    try {
      g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
      g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.translate(canvasWidth / 2.0, canvasHeight / 2.0);
      g.rotate(turn);
      g.translate(-width / 2.0, -height / 2.0);
      g.drawImage(source, 0, 0, width, height, null);
    } finally {
      g.dispose();
    }
    // Fade by lowering each pixel's opacity and leaving its colour alone. Drawing with a faint
    // brush instead would round the colours to the few steps a faint pixel can hold.
    float strength = strength(fade);
    int[] pixels = canvas.getRGB(0, 0, canvasWidth, canvasHeight, null, 0, canvasWidth);
    for (int i = 0; i < pixels.length; i++) {
      int alpha = Math.round((pixels[i] >>> 24) * strength);
      pixels[i] = (alpha << 24) | (pixels[i] & 0x00FFFFFF);
    }
    canvas.setRGB(0, 0, canvasWidth, canvasHeight, pixels, 0, canvasWidth);
    return png(canvas);
  }

  /**
   * The logo in pure black and white, for a thermal roll that prints no grey. See-through parts
   * count as paper. The split between ink and paper is found from the picture's own tones (Otsu),
   * so a pale logo still prints.
   *
   * @param stored the stored logo (PNG or JPEG)
   * @return a two-colour PNG of the same size, or {@code null} when the bytes cannot be read
   */
  public static BrandingImage blackAndWhite(byte[] stored) {
    BufferedImage source = read(stored);
    if (source == null) {
      return null;
    }
    int width = source.getWidth();
    int height = source.getHeight();
    BufferedImage onPaper = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = onPaper.createGraphics();
    try {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, width, height);
      g.drawImage(source, 0, 0, null);
    } finally {
      g.dispose();
    }

    int[] pixels = onPaper.getRGB(0, 0, width, height, null, 0, width);
    int[] tones = new int[pixels.length];
    int[] histogram = new int[256];
    for (int i = 0; i < pixels.length; i++) {
      int rgb = pixels[i];
      int tone =
          (int) Math.round(0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF));
      tones[i] = tone;
      histogram[tone]++;
    }
    int split = split(histogram, pixels.length);

    BufferedImage twoColour = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY);
    for (int i = 0; i < tones.length; i++) {
      twoColour.setRGB(i % width, i / width, tones[i] <= split ? 0xFF000000 : 0xFFFFFFFF);
    }
    return png(twoColour);
  }

  /**
   * Otsu's threshold: the tone that best separates the darker pixels from the lighter ones. A
   * picture of one tone has nothing to separate; it is split at mid grey.
   */
  static int split(int[] histogram, int total) {
    long sum = 0;
    for (int tone = 0; tone < 256; tone++) {
      sum += (long) tone * histogram[tone];
    }
    long darkSum = 0;
    long darkCount = 0;
    double best = 0;
    int split = 127;
    for (int tone = 0; tone < 256; tone++) {
      darkCount += histogram[tone];
      if (darkCount == 0) {
        continue;
      }
      long lightCount = total - darkCount;
      if (lightCount == 0) {
        break;
      }
      darkSum += (long) tone * histogram[tone];
      double darkMean = (double) darkSum / darkCount;
      double lightMean = (double) (sum - darkSum) / lightCount;
      double between = (double) darkCount * lightCount * (darkMean - lightMean) * (darkMean - lightMean);
      if (between > best) {
        best = between;
        split = tone;
      }
    }
    return split;
  }

  private static BufferedImage read(byte[] stored) {
    if (stored == null || stored.length == 0) {
      return null;
    }
    try {
      return ImageIO.read(new ByteArrayInputStream(stored));
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  private static BrandingImage png(BufferedImage image) {
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      ImageIO.write(image, "png", out);
      return new BrandingImage(out.toByteArray(), BrandingImageIntake.PNG, image.getWidth(), image.getHeight());
    } catch (IOException e) {
      throw new IllegalStateException("Could not encode image as png", e);
    }
  }
}
