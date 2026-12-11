package com.inventory.product.branding;

/**
 * An uploaded image after {@link BrandingImageIntake}: re-encoded, inside its kind's box and size cap.
 *
 * @param bytes the encoded image
 * @param contentType {@code image/png} or {@code image/jpeg}, decided from the pixels written
 * @param width pixels
 * @param height pixels
 */
public record BrandingImage(byte[] bytes, String contentType, int width, int height) {}
