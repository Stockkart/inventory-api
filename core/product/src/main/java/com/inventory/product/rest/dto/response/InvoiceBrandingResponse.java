package com.inventory.product.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The shop's logo, signature and watermark as the settings page sees them. All three parts are
 * always there; a part with no image has {@code present: false}, {@code enabled: false} and
 * {@code null} measurements. Where the image is stored is never included; its bytes come from
 * {@code GET /invoice-settings/branding/{kind}}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceBrandingResponse {

  /** True for the shop's owner, admins and managers: they may upload, remove and change choices. */
  private boolean canEdit;

  private Logo logo;
  private Signature signature;
  private Watermark watermark;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Logo {
    private boolean present;
    private boolean enabled;
    private String position;
    private String size;
    private Integer width;
    private Integer height;
    private Integer bytes;
    private Instant updatedAt;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Signature {
    private boolean present;
    private boolean enabled;
    private String size;
    private Integer width;
    private Integer height;
    private Integer bytes;
    private Instant updatedAt;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Watermark {
    private boolean present;
    private boolean enabled;
    private String placement;
    private String fade;
    private Integer width;
    private Integer height;
    private Integer bytes;
    private Instant updatedAt;
  }
}
