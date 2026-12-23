package com.inventory.product.branding;

import com.inventory.common.exception.ValidationException;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;

/**
 * Turns an uploaded file into a small, safe image for a shop's bills, or refuses it with a message
 * the shop can act on.
 *
 * <p>The format is decided from the bytes (the ImageIO reader that recognises them), never from a
 * file name or a declared content type, and only PNG and JPEG are accepted. Width and height are
 * read from the header and checked before any pixel is decoded. The image is then decoded, shrunk
 * (never enlarged) to fit the kind's box and written again from its pixels, so metadata and
 * anything appended to the file are not kept. A picture with see-through pixels stays a PNG;
 * otherwise the smaller of PNG and JPEG is kept. When the result is over the kind's size cap the
 * picture is made smaller (and a JPEG coarser) until it fits.
 *
 * <p>Holds no state and touches no disk: all streams are in memory.
 */
@Component
public class BrandingImageIntake {

  /** Largest accepted upload, in bytes (2 MB). */
  public static final int MAX_INPUT_BYTES = 2 * 1024 * 1024;

  /** Largest accepted width and height of the upload, in pixels. */
  public static final int MAX_SOURCE_SIDE = 4000;

  public static final String PNG = "image/png";
  public static final String JPEG = "image/jpeg";

  public static final String EMPTY_MESSAGE = "Choose an image to upload";
  public static final String TOO_LARGE_MESSAGE = "Image must be at most 2 MB";
  static final String NOT_IMAGE_MESSAGE = "Image must be a PNG or JPEG";
  static final String TOO_MANY_PIXELS_MESSAGE =
      "Image must be at most 4000 pixels wide and 4000 pixels tall";
  static final String UNREADABLE_MESSAGE =
      "Image could not be read; save it again as PNG or JPEG and try again";
  static final String TOO_DETAILED_MESSAGE =
      "Image has too much detail to store; try a simpler one";

  /** JPEG quality tried first, then coarser ones before the picture is made smaller. */
  private static final float[] JPEG_QUALITIES = {0.85f, 0.75f, 0.65f};

  /** Each step down keeps this share of the width and height. */
  private static final double STEP = 0.85;

  /** A picture is not shrunk below this many pixels on its longer side to meet the size cap. */
  private static final int MIN_LONG_SIDE = 64;

  /**
   * @param bytes the uploaded file
   * @param kind what the image is for; decides the box and the size cap
   * @return the re-encoded image, at most {@code kind.maxWidth} × {@code kind.maxHeight} pixels and
   *     {@code kind.maxBytes} bytes
   * @throws ValidationException when the upload is empty, over 2 MB, not a PNG or JPEG, over 4000
   *     pixels on a side, unreadable, or cannot be brought under the size cap
   */
  public BrandingImage process(byte[] bytes, BrandingKind kind) {
    if (kind == null) {
      throw new ValidationException("Image kind is required");
    }
    return process(bytes, new ImageBox(kind.maxWidth, kind.maxHeight, kind.maxBytes));
  }

  /** As {@link #process(byte[], BrandingKind)}, for a box that is not one of the bill images. */
  public BrandingImage process(byte[] bytes, ImageBox box) {
    if (bytes == null || bytes.length == 0) {
      throw new ValidationException(EMPTY_MESSAGE);
    }
    if (bytes.length > MAX_INPUT_BYTES) {
      throw new ValidationException(TOO_LARGE_MESSAGE);
    }
    BufferedImage source = decode(bytes);
    int sourceWidth = source.getWidth();
    int sourceHeight = source.getHeight();
    boolean alphaChannel = source.getColorModel().hasAlpha();

    // never above 1: a small picture is kept at its size, not enlarged
    double fit =
        Math.min(
            1.0,
            Math.min(
                (double) box.maxWidth() / sourceWidth, (double) box.maxHeight() / sourceHeight));
    Boolean seeThrough = null;
    for (double factor = fit; ; factor *= STEP) {
      int width = side(sourceWidth, factor, box.maxWidth());
      int height = side(sourceHeight, factor, box.maxHeight());
      if (factor < fit && Math.max(width, height) < MIN_LONG_SIDE) {
        throw new ValidationException(TOO_DETAILED_MESSAGE);
      }
      BufferedImage scaled =
          scale(
              source,
              width,
              height,
              alphaChannel ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
      if (seeThrough == null) {
        // an alpha channel with every pixel solid has no transparency to keep
        seeThrough = alphaChannel && hasSeeThroughPixel(scaled);
      }
      if (alphaChannel && !seeThrough) {
        scaled = scale(scaled, width, height, BufferedImage.TYPE_INT_RGB);
      }
      BrandingImage fitted = encodeWithin(scaled, seeThrough, box.maxBytes());
      if (fitted != null) {
        return fitted;
      }
    }
  }

  private static int side(int source, double factor, int max) {
    return (int) Math.min(max, Math.min(source, Math.max(1, Math.round(source * factor))));
  }

  /** The smallest encoding of the picture when it is within {@code maxBytes}; else null. */
  private static BrandingImage encodeWithin(BufferedImage image, boolean seeThrough, int maxBytes) {
    byte[] png = writePng(image);
    if (seeThrough) {
      return png.length <= maxBytes ? result(png, PNG, image) : null;
    }
    byte[] jpeg = writeJpeg(image, JPEG_QUALITIES[0]);
    if (Math.min(png.length, jpeg.length) <= maxBytes) {
      return png.length <= jpeg.length ? result(png, PNG, image) : result(jpeg, JPEG, image);
    }
    for (int i = 1; i < JPEG_QUALITIES.length; i++) {
      jpeg = writeJpeg(image, JPEG_QUALITIES[i]);
      if (jpeg.length <= maxBytes) {
        return result(jpeg, JPEG, image);
      }
    }
    return null;
  }

  private static BrandingImage result(byte[] bytes, String contentType, BufferedImage image) {
    return new BrandingImage(bytes, contentType, image.getWidth(), image.getHeight());
  }

  /**
   * Decodes a PNG or JPEG. The reader is picked from the bytes; the size is read from the header
   * and checked before the pixels are allocated.
   */
  private static BufferedImage decode(byte[] bytes) {
    try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) {
        throw new ValidationException(NOT_IMAGE_MESSAGE);
      }
      ImageReader reader = readers.next();
      try {
        String format = reader.getFormatName().toLowerCase(Locale.ROOT);
        if (!"png".equals(format) && !"jpeg".equals(format) && !"jpg".equals(format)) {
          throw new ValidationException(NOT_IMAGE_MESSAGE);
        }
        reader.setInput(in, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (width < 1 || height < 1) {
          throw new ValidationException(UNREADABLE_MESSAGE);
        }
        if (width > MAX_SOURCE_SIDE || height > MAX_SOURCE_SIDE) {
          throw new ValidationException(TOO_MANY_PIXELS_MESSAGE);
        }
        BufferedImage image = reader.read(0);
        if (image == null) {
          throw new ValidationException(UNREADABLE_MESSAGE);
        }
        return image;
      } finally {
        reader.dispose();
      }
    } catch (ValidationException e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      throw new ValidationException(UNREADABLE_MESSAGE);
    }
  }

  /**
   * Draws the picture at the target size onto a new image of the given type. Shrinks by halves
   * with smooth interpolation, so a large picture does not lose thin lines in one big jump.
   */
  private static BufferedImage scale(BufferedImage source, int targetWidth, int targetHeight, int type) {
    BufferedImage current = source;
    int width = source.getWidth();
    int height = source.getHeight();
    do {
      width = Math.max(targetWidth, width / 2);
      height = Math.max(targetHeight, height / 2);
      BufferedImage next = new BufferedImage(width, height, type);
      Graphics2D g = next.createGraphics();
      try {
        g.setComposite(AlphaComposite.Src);
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(current, 0, 0, width, height, null);
      } finally {
        g.dispose();
      }
      current = next;
    } while (width != targetWidth || height != targetHeight);
    return current;
  }

  private static boolean hasSeeThroughPixel(BufferedImage image) {
    int width = image.getWidth();
    int[] row = new int[width];
    for (int y = 0; y < image.getHeight(); y++) {
      image.getRGB(0, y, width, 1, row, 0, width);
      for (int argb : row) {
        if ((argb >>> 24) != 0xFF) {
          return true;
        }
      }
    }
    return false;
  }

  private static byte[] writePng(BufferedImage image) {
    return write(image, "png", 0f);
  }

  private static byte[] writeJpeg(BufferedImage image, float quality) {
    return write(image, "jpeg", quality);
  }

  /**
   * Encodes the pixels only (no metadata). {@code quality} is the JPEG quality; for PNG 0 asks
   * for the strongest compression.
   */
  private static byte[] write(BufferedImage image, String format, float quality) {
    Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(format);
    if (!writers.hasNext()) {
      throw new IllegalStateException("No image writer for " + format);
    }
    ImageWriter writer = writers.next();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      if (param.canWriteCompressed()) {
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        if (param.getCompressionTypes() != null && param.getCompressionType() == null) {
          param.setCompressionType(param.getCompressionTypes()[0]);
        }
        param.setCompressionQuality(quality);
      }
      writer.setOutput(out);
      writer.write(null, new IIOImage(image, null, null), param);
      out.flush();
    } catch (IOException e) {
      throw new IllegalStateException("Could not encode image as " + format, e);
    } finally {
      writer.dispose();
    }
    return bytes.toByteArray();
  }
}
