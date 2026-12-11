package com.inventory.product.branding;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.branding.BrandingChoices.Fade;
import com.inventory.product.branding.BrandingChoices.Placement;
import com.inventory.product.branding.BrandingChoices.Position;
import com.inventory.product.branding.BrandingChoices.Size;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.rest.dto.request.UpdateInvoiceBrandingRequest;
import com.inventory.product.rest.dto.response.InvoiceBrandingResponse;
import org.springframework.util.StringUtils;

/**
 * Moves invoice branding between the stored form, the request and the response. Hand-written: the
 * response must never carry the asset key, and a request changes only the fields it sends.
 */
public final class InvoiceBrandingMapper {

  private InvoiceBrandingMapper() {}

  /** The stored part for a kind, or {@code null}. */
  public static InvoiceBranding.Part part(InvoiceBranding branding, BrandingKind kind) {
    if (branding == null) {
      return null;
    }
    return switch (kind) {
      case LOGO -> branding.getLogo();
      case SIGNATURE -> branding.getSignature();
      case WATERMARK -> branding.getWatermark();
    };
  }

  /** The stored part for a kind, created with the default choices when it is not there yet. */
  public static InvoiceBranding.Part partOrNew(InvoiceBranding branding, BrandingKind kind) {
    switch (kind) {
      case LOGO:
        if (branding.getLogo() == null) {
          branding.setLogo(new InvoiceBranding.Logo());
        }
        return branding.getLogo();
      case SIGNATURE:
        if (branding.getSignature() == null) {
          branding.setSignature(new InvoiceBranding.Signature());
        }
        return branding.getSignature();
      default:
        if (branding.getWatermark() == null) {
          branding.setWatermark(new InvoiceBranding.Watermark());
        }
        return branding.getWatermark();
    }
  }

  /** Removes a kind's part (image and choices). */
  public static void clear(InvoiceBranding branding, BrandingKind kind) {
    switch (kind) {
      case LOGO -> branding.setLogo(null);
      case SIGNATURE -> branding.setSignature(null);
      case WATERMARK -> branding.setWatermark(null);
    }
  }

  /** True when no part is set, so the whole object can be dropped from the document. */
  public static boolean isEmpty(InvoiceBranding branding) {
    return branding == null
        || (branding.getLogo() == null
            && branding.getSignature() == null
            && branding.getWatermark() == null);
  }

  /** True when the part has an uploaded image. */
  public static boolean hasImage(InvoiceBranding.Part part) {
    return part != null && StringUtils.hasText(part.getAssetKey());
  }

  /**
   * Applies the choices a request sends; fields it leaves {@code null} keep their value. Every
   * value is checked before anything is changed, so a refused request changes nothing.
   *
   * @param current the stored branding, or {@code null}
   * @return {@code current} (created when it was {@code null} and the request sets something)
   * @throws ValidationException when a choice is not one of the allowed values
   */
  public static InvoiceBranding applyChoices(
      InvoiceBranding current, UpdateInvoiceBrandingRequest request) {
    if (request == null) {
      return current;
    }
    UpdateInvoiceBrandingRequest.Logo logo = request.getLogo();
    UpdateInvoiceBrandingRequest.Signature signature = request.getSignature();
    UpdateInvoiceBrandingRequest.Watermark watermark = request.getWatermark();

    String logoPosition =
        logo == null ? null : BrandingChoices.parse(Position.class, logo.getPosition(), "Logo position");
    String logoSize =
        logo == null ? null : BrandingChoices.parse(Size.class, logo.getSize(), "Logo size");
    String signatureSize =
        signature == null
            ? null
            : BrandingChoices.parse(Size.class, signature.getSize(), "Signature size");
    String watermarkPlacement =
        watermark == null
            ? null
            : BrandingChoices.parse(Placement.class, watermark.getPlacement(), "Watermark placement");
    String watermarkFade =
        watermark == null
            ? null
            : BrandingChoices.parse(Fade.class, watermark.getFade(), "Watermark fade");

    InvoiceBranding branding = current;
    if (logo != null && (logo.getEnabled() != null || logoPosition != null || logoSize != null)) {
      branding = branding != null ? branding : new InvoiceBranding();
      InvoiceBranding.Logo part = (InvoiceBranding.Logo) partOrNew(branding, BrandingKind.LOGO);
      if (logo.getEnabled() != null) {
        part.setEnabled(logo.getEnabled());
      }
      if (logoPosition != null) {
        part.setPosition(logoPosition);
      }
      if (logoSize != null) {
        part.setSize(logoSize);
      }
    }
    if (signature != null && (signature.getEnabled() != null || signatureSize != null)) {
      branding = branding != null ? branding : new InvoiceBranding();
      InvoiceBranding.Signature part =
          (InvoiceBranding.Signature) partOrNew(branding, BrandingKind.SIGNATURE);
      if (signature.getEnabled() != null) {
        part.setEnabled(signature.getEnabled());
      }
      if (signatureSize != null) {
        part.setSize(signatureSize);
      }
    }
    if (watermark != null
        && (watermark.getEnabled() != null || watermarkPlacement != null || watermarkFade != null)) {
      branding = branding != null ? branding : new InvoiceBranding();
      InvoiceBranding.Watermark part =
          (InvoiceBranding.Watermark) partOrNew(branding, BrandingKind.WATERMARK);
      if (watermark.getEnabled() != null) {
        part.setEnabled(watermark.getEnabled());
      }
      if (watermarkPlacement != null) {
        part.setPlacement(watermarkPlacement);
      }
      if (watermarkFade != null) {
        part.setFade(watermarkFade);
      }
    }
    return branding;
  }

  /**
   * Replaces stored choices that are missing or no longer allowed with the defaults, in place, so
   * readers (the response, bill printing) always see an allowed value.
   */
  public static void resolveChoices(InvoiceBranding branding) {
    if (branding == null) {
      return;
    }
    InvoiceBranding.Logo logo = branding.getLogo();
    if (logo != null) {
      logo.setPosition(
          BrandingChoices.storedOrDefault(
              Position.class, logo.getPosition(), BrandingChoices.DEFAULT_LOGO_POSITION));
      logo.setSize(
          BrandingChoices.storedOrDefault(Size.class, logo.getSize(), BrandingChoices.DEFAULT_LOGO_SIZE));
    }
    InvoiceBranding.Signature signature = branding.getSignature();
    if (signature != null) {
      signature.setSize(
          BrandingChoices.storedOrDefault(
              Size.class, signature.getSize(), BrandingChoices.DEFAULT_SIGNATURE_SIZE));
    }
    InvoiceBranding.Watermark watermark = branding.getWatermark();
    if (watermark != null) {
      watermark.setPlacement(
          BrandingChoices.storedOrDefault(
              Placement.class, watermark.getPlacement(), BrandingChoices.DEFAULT_WATERMARK_PLACEMENT));
      watermark.setFade(
          BrandingChoices.storedOrDefault(
              Fade.class, watermark.getFade(), BrandingChoices.DEFAULT_WATERMARK_FADE));
    }
  }

  /**
   * The response for the settings page: all three parts, with {@code present: false} and the
   * default choices where nothing is stored. The asset key is left out on purpose.
   *
   * @param stored the stored branding, or {@code null}
   * @param canEdit whether the caller may upload, remove and change choices
   */
  public static InvoiceBrandingResponse toResponse(InvoiceBranding stored, boolean canEdit) {
    InvoiceBranding.Logo logo = stored != null ? stored.getLogo() : null;
    InvoiceBranding.Signature signature = stored != null ? stored.getSignature() : null;
    InvoiceBranding.Watermark watermark = stored != null ? stored.getWatermark() : null;
    boolean hasLogo = hasImage(logo);
    boolean hasSignature = hasImage(signature);
    boolean hasWatermark = hasImage(watermark);

    InvoiceBrandingResponse.Logo logoResponse =
        new InvoiceBrandingResponse.Logo(
            hasLogo,
            hasLogo && logo.isEnabled(),
            BrandingChoices.storedOrDefault(
                Position.class,
                logo != null ? logo.getPosition() : null,
                BrandingChoices.DEFAULT_LOGO_POSITION),
            BrandingChoices.storedOrDefault(
                Size.class, logo != null ? logo.getSize() : null, BrandingChoices.DEFAULT_LOGO_SIZE),
            hasLogo ? logo.getWidth() : null,
            hasLogo ? logo.getHeight() : null,
            hasLogo ? logo.getBytes() : null,
            hasLogo ? logo.getUpdatedAt() : null);
    InvoiceBrandingResponse.Signature signatureResponse =
        new InvoiceBrandingResponse.Signature(
            hasSignature,
            hasSignature && signature.isEnabled(),
            BrandingChoices.storedOrDefault(
                Size.class,
                signature != null ? signature.getSize() : null,
                BrandingChoices.DEFAULT_SIGNATURE_SIZE),
            hasSignature ? signature.getWidth() : null,
            hasSignature ? signature.getHeight() : null,
            hasSignature ? signature.getBytes() : null,
            hasSignature ? signature.getUpdatedAt() : null);
    InvoiceBrandingResponse.Watermark watermarkResponse =
        new InvoiceBrandingResponse.Watermark(
            hasWatermark,
            hasWatermark && watermark.isEnabled(),
            BrandingChoices.storedOrDefault(
                Placement.class,
                watermark != null ? watermark.getPlacement() : null,
                BrandingChoices.DEFAULT_WATERMARK_PLACEMENT),
            BrandingChoices.storedOrDefault(
                Fade.class,
                watermark != null ? watermark.getFade() : null,
                BrandingChoices.DEFAULT_WATERMARK_FADE),
            hasWatermark ? watermark.getWidth() : null,
            hasWatermark ? watermark.getHeight() : null,
            hasWatermark ? watermark.getBytes() : null,
            hasWatermark ? watermark.getUpdatedAt() : null);
    return new InvoiceBrandingResponse(canEdit, logoResponse, signatureResponse, watermarkResponse);
  }
}
