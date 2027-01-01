package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Shop-level sale invoice defaults: print layout + field visibility + footer.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "shop_invoice_settings")
public class ShopInvoiceSettingsDocument {

  @Id
  private String id;

  @Indexed(unique = true)
  private String shopId;

  /** {@code NORMAL}, {@code DOT_MATRIX}, {@code THERMAL_3INCH} or {@code THERMAL_2INCH}. */
  private String defaultPrinterType = "NORMAL";

  private String footerNote = "";

  private InvoiceFieldVisibility regularFields;

  private InvoiceFieldVisibility basicFields;

  /**
   * Logo, signature and watermark for the shop's bills. {@code null} (every shop before this
   * field existed, and any shop that has uploaded nothing) means no images: bills print as before.
   */
  private InvoiceBranding branding;

  private Instant updatedAt;

  private String updatedByUserId;
}
