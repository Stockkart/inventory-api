package com.inventory.documentservice.domain;

import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.api.InvoiceBrandingView;
import java.util.Locale;
import org.thymeleaf.context.Context;

/**
 * Hands a shop's logo, signature and watermark to a bill template, at the size each printer's
 * page gives them:
 *
 * <ul>
 *   <li>A4: logo, signature and watermark;
 *   <li>thermal rolls: the logo only;
 *   <li>dot matrix: nothing (it prints characters).
 * </ul>
 *
 * <p>A template variable is set only for an image that prints, so a bill without that image
 * renders as it did before these existed. Sizes are worked out here in millimetres from the
 * image's own proportions: the PDF renderer does not shrink an image to fit a box by itself.
 */
public final class PrintBranding {

  private static final String PNG_URI = "data:image/png;base64,";
  private static final String JPEG_URI = "data:image/jpeg;base64,";

  /** Logo heights for small, medium, large, and the widest a logo may get. */
  private static final double[] A4_LOGO_HEIGHTS_MM = {12, 18, 26};

  private static final double A4_LOGO_MAX_WIDTH_MM = 70;

  private static final double[] THERMAL_LOGO_HEIGHTS_MM = {8, 12, 16};
  private static final double THERMAL_LOGO_MAX_WIDTH_MM = 50;
  private static final double NARROW_ROLL_LOGO_MAX_WIDTH_MM = 40;

  private static final double[] SIGNATURE_HEIGHTS_MM = {10, 15, 22};
  private static final double SIGNATURE_MAX_WIDTH_MM = 60;

  /**
   * The watermark fits inside a square in the middle of the page whose side is this share of the
   * page's width: two thirds, which is 140 mm on A4.
   */
  private static final double WATERMARK_BOX_PERCENT = 100.0 * 140 / 210;

  private static final double A4_WIDTH_MM = 210;
  private static final double A4_HEIGHT_MM = 297;

  private PrintBranding() {}

  /**
   * Sets {@code logoSrc}, {@code logoStyle}, {@code logoSpacerStyle}, {@code logoPosition}, {@code signatureSrc}, {@code
   * signatureStyle}, {@code watermarkSrc}, {@code watermarkStyle} and {@code hasBranding} for the
   * images this printer shows.
   *
   * @param view what the shop prints, or {@code null} for nothing
   */
  public static void apply(Context context, InvoiceBrandingView view, PrinterType printerType) {
    if (view == null || printerType == null || printerType == PrinterType.DOT_MATRIX) {
      return;
    }
    boolean a4 = printerType == PrinterType.NORMAL;
    boolean any = false;

    if (usable(view.logo())) {
      double height = pick(a4 ? A4_LOGO_HEIGHTS_MM : THERMAL_LOGO_HEIGHTS_MM, view.logoSize());
      double maxWidth =
          switch (printerType) {
            case NORMAL -> A4_LOGO_MAX_WIDTH_MM;
            case THERMAL_2INCH -> NARROW_ROLL_LOGO_MAX_WIDTH_MM;
            default -> THERMAL_LOGO_MAX_WIDTH_MM;
          };
      double[] size = fit(view.logo(), maxWidth, height);
      context.setVariable("logoSrc", view.logo().dataUri());
      context.setVariable("logoStyle", box(view.logo(), maxWidth, height));
      context.setVariable("logoPosition", position(view.logoPosition()));
      // An empty space as wide as the logo for the other side of the header, so the shop's name
      // and address stay in the middle of the page whichever side the logo is on.
      context.setVariable("logoSpacerStyle", String.format(Locale.ROOT, "width:%.1fmm", size[0]));
      any = true;
    }
    if (a4 && usable(view.signature())) {
      double height = pick(SIGNATURE_HEIGHTS_MM, view.signatureSize());
      context.setVariable("signatureSrc", view.signature().dataUri());
      context.setVariable("signatureStyle", box(view.signature(), SIGNATURE_MAX_WIDTH_MM, height));
      any = true;
    }
    if (a4 && usable(view.watermark())) {
      context.setVariable("watermarkSrc", view.watermark().dataUri());
      context.setVariable("watermarkStyle", watermarkStyle(view.watermark()));
      any = true;
    }
    if (any) {
      context.setVariable("hasBranding", true);
    }
  }

  /**
   * Centred on an A4 page. Width and left edge are shares of the page's width and the top edge a
   * share of its height, so the watermark keeps its proportion in the narrower on-screen preview
   * too. (The PDF renderer ignores a percentage margin on a fixed element, so the usual "half
   * way down, then half its own height back up" is not available.)
   */
  private static String watermarkStyle(InvoiceBrandingView.Image image) {
    double scale = WATERMARK_BOX_PERCENT / Math.max(image.widthPx(), image.heightPx());
    double width = image.widthPx() * scale;
    double heightMm = A4_WIDTH_MM * image.heightPx() * scale / 100;
    double top = 100 * (A4_HEIGHT_MM - heightMm) / 2 / A4_HEIGHT_MM;
    return String.format(
        Locale.ROOT, "width:%.2f%%;left:%.2f%%;top:%.2f%%", width, (100 - width) / 2, top);
  }

  /** Only an image the server encoded itself: a PNG or JPEG data URI with real dimensions. */
  private static boolean usable(InvoiceBrandingView.Image image) {
    return image != null
        && image.dataUri() != null
        && (image.dataUri().startsWith(PNG_URI) || image.dataUri().startsWith(JPEG_URI))
        && image.widthPx() > 0
        && image.heightPx() > 0;
  }

  private static double pick(double[] smallMediumLarge, String size) {
    if ("SMALL".equalsIgnoreCase(size)) {
      return smallMediumLarge[0];
    }
    if ("LARGE".equalsIgnoreCase(size)) {
      return smallMediumLarge[2];
    }
    return smallMediumLarge[1];
  }

  private static String position(String position) {
    if ("CENTER".equalsIgnoreCase(position)) {
      return "center";
    }
    if ("RIGHT".equalsIgnoreCase(position)) {
      return "right";
    }
    return "left";
  }

  private static String box(InvoiceBrandingView.Image image, double maxWidthMm, double heightMm) {
    double[] size = fit(image, maxWidthMm, heightMm);
    return String.format(Locale.ROOT, "width:%.1fmm;height:%.1fmm", size[0], size[1]);
  }

  /** The largest size with the image's proportions that is inside the box. */
  private static double[] fit(InvoiceBrandingView.Image image, double maxWidthMm, double maxHeightMm) {
    double scale =
        Math.min(maxWidthMm / image.widthPx(), maxHeightMm / image.heightPx());
    return new double[] {image.widthPx() * scale, image.heightPx() * scale};
  }
}
