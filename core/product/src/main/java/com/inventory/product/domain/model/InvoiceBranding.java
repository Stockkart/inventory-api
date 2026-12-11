package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A shop's images for its bills: logo, signature and watermark, each with how it is shown.
 * Stored inside {@link ShopInvoiceSettingsDocument}. A part is {@code null} until the shop uploads
 * that image or picks a choice for it; a shop with no branding prints as before.
 *
 * <p>The image bytes are not here: {@link Part#getAssetKey()} names them in the shop asset store.
 * Choice values are upper-case strings, like {@code defaultPrinterType}.
 */
@Data
@NoArgsConstructor
public class InvoiceBranding {

  private Logo logo;

  private Signature signature;

  private Watermark watermark;

  /** What every image carries. */
  @Data
  @NoArgsConstructor
  public abstract static class Part {

    /**
     * Where the bytes are in the shop asset store; {@code null} when no image is uploaded (only
     * choices were saved). Never sent to a client.
     */
    private String assetKey;

    /** {@code image/png} or {@code image/jpeg}. */
    private String contentType;

    /** Pixels. */
    private Integer width;

    /** Pixels. */
    private Integer height;

    /** Size of the stored image. */
    private Integer bytes;

    /** When the image was last uploaded. */
    private Instant updatedAt;

    /** Whether the image is printed. On by default when an image is first uploaded. */
    private boolean enabled = true;
  }

  @Data
  @NoArgsConstructor
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Logo extends Part {

    /** {@code LEFT} (default), {@code CENTER} or {@code RIGHT}. */
    private String position = "LEFT";

    /** {@code SMALL}, {@code MEDIUM} (default) or {@code LARGE}. */
    private String size = "MEDIUM";
  }

  @Data
  @NoArgsConstructor
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Signature extends Part {

    /** {@code SMALL}, {@code MEDIUM} (default) or {@code LARGE}. */
    private String size = "MEDIUM";
  }

  @Data
  @NoArgsConstructor
  @EqualsAndHashCode(callSuper = true)
  @ToString(callSuper = true)
  public static class Watermark extends Part {

    /** {@code CENTER} (default) or {@code DIAGONAL}. */
    private String placement = "CENTER";

    /** {@code LIGHT} (default), {@code MEDIUM} or {@code STRONG}. */
    private String fade = "LIGHT";
  }

  /** A deep copy; {@code null} for {@code null}. */
  public static InvoiceBranding copy(InvoiceBranding src) {
    if (src == null) {
      return null;
    }
    InvoiceBranding copy = new InvoiceBranding();
    if (src.getLogo() != null) {
      Logo logo = new Logo();
      copyPart(src.getLogo(), logo);
      logo.setPosition(src.getLogo().getPosition());
      logo.setSize(src.getLogo().getSize());
      copy.setLogo(logo);
    }
    if (src.getSignature() != null) {
      Signature signature = new Signature();
      copyPart(src.getSignature(), signature);
      signature.setSize(src.getSignature().getSize());
      copy.setSignature(signature);
    }
    if (src.getWatermark() != null) {
      Watermark watermark = new Watermark();
      copyPart(src.getWatermark(), watermark);
      watermark.setPlacement(src.getWatermark().getPlacement());
      watermark.setFade(src.getWatermark().getFade());
      copy.setWatermark(watermark);
    }
    return copy;
  }

  private static void copyPart(Part src, Part target) {
    target.setAssetKey(src.getAssetKey());
    target.setContentType(src.getContentType());
    target.setWidth(src.getWidth());
    target.setHeight(src.getHeight());
    target.setBytes(src.getBytes());
    target.setUpdatedAt(src.getUpdatedAt());
    target.setEnabled(src.isEnabled());
  }
}
