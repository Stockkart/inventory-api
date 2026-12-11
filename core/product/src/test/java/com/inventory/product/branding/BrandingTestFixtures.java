package com.inventory.product.branding;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Random;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Test images built in code (no binary fixtures). */
public final class BrandingTestFixtures {

  private BrandingTestFixtures() {}

  /** Every pixel random: the worst case for compression. */
  public static BufferedImage noise(int width, int height, boolean alpha, long seed) {
    Random random = new Random(seed);
    BufferedImage image = new BufferedImage(width, height, type(alpha));
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int argb = random.nextInt();
        image.setRGB(x, y, alpha ? argb : argb | 0xFF000000);
      }
    }
    return image;
  }

  /** A colour ramp with a little noise on top, like a photo. */
  public static BufferedImage photo(int width, int height, long seed) {
    Random random = new Random(seed);
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int r = clamp(255 * x / Math.max(1, width - 1) + random.nextInt(61) - 30);
        int g = clamp(255 * y / Math.max(1, height - 1) + random.nextInt(61) - 30);
        int b = clamp(128 + random.nextInt(61) - 30);
        image.setRGB(x, y, 0xFF000000 | r << 16 | g << 8 | b);
      }
    }
    return image;
  }

  /** One colour everywhere; with {@code alpha} the left half is fully see-through. */
  public static BufferedImage flat(int width, int height, boolean alpha, int rgb) {
    BufferedImage image = new BufferedImage(width, height, type(alpha));
    java.awt.Graphics2D g = image.createGraphics();
    try {
      g.setColor(new java.awt.Color(0xFF000000 | rgb, true));
      int clear = alpha ? width / 2 : 0;
      g.fillRect(clear, 0, width - clear, height);
    } finally {
      g.dispose();
    }
    return image;
  }

  public static byte[] png(BufferedImage image) {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      ImageIO.write(image, "png", out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static byte[] jpeg(BufferedImage image, float quality) {
    ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      param.setCompressionQuality(quality);
      writer.setOutput(out);
      writer.write(null, new IIOImage(image, null, null), param);
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      writer.dispose();
    }
    return bytes.toByteArray();
  }

  public static BufferedImage decode(byte[] bytes) {
    try {
      return ImageIO.read(new ByteArrayInputStream(bytes));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static int type(boolean alpha) {
    return alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
  }

  private static int clamp(int value) {
    return Math.max(0, Math.min(255, value));
  }
}
