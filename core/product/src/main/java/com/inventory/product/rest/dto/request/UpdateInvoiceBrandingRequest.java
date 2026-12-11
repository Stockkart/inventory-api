package com.inventory.product.rest.dto.request;

import lombok.Data;

/**
 * How the shop's logo, signature and watermark are shown on its bills. Every field is optional:
 * {@code null} leaves the saved value as it is. The images themselves are uploaded separately
 * ({@code PUT /invoice-settings/branding/{kind}}).
 */
@Data
public class UpdateInvoiceBrandingRequest {

  private Logo logo;
  private Signature signature;
  private Watermark watermark;

  @Data
  public static class Logo {
    private Boolean enabled;

    /** {@code LEFT}, {@code CENTER} or {@code RIGHT}. */
    private String position;

    /** {@code SMALL}, {@code MEDIUM} or {@code LARGE}. */
    private String size;
  }

  @Data
  public static class Signature {
    private Boolean enabled;

    /** {@code SMALL}, {@code MEDIUM} or {@code LARGE}. */
    private String size;
  }

  @Data
  public static class Watermark {
    private Boolean enabled;

    /** {@code CENTER} or {@code DIAGONAL}. */
    private String placement;

    /** {@code LIGHT}, {@code MEDIUM} or {@code STRONG}. */
    private String fade;
  }
}
