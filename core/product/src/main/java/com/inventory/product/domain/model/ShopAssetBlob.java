package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One stored shop file (an invoice logo, signature or watermark) when files are kept in the
 * database ({@code assets.store=database}). Keyed by the object key, which starts with
 * {@code shops/{shopId}/}; read and written only through {@code DatabaseShopAssetStore}, never
 * served from a public URL.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "shop_asset_blobs")
public class ShopAssetBlob {

  /** The object key, e.g. {@code shops/{shopId}/invoice/logo-{uuid}.png}. */
  @Id
  private String key;

  private byte[] bytes;

  /** {@code image/png} or {@code image/jpeg}, as written by the image intake. */
  private String contentType;

  private Instant createdAt;
}
