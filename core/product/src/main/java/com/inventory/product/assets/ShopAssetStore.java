package com.inventory.product.assets;

import java.util.Optional;

/**
 * Storage for a shop's files (invoice logo, signature, watermark, cafe dish photos). Exactly one
 * implementation is active, chosen by {@code assets.store}: the database (default) or a
 * Cloudflare R2 bucket. No file has a URL of its own, and the bucket needs no public access: the
 * bytes leave only through the API. Branding files leave through authenticated endpoints; a dish
 * photo also leaves through {@code GET /api/public/cafe/t/{qrToken}/photos/{file}}, which needs
 * no login (a guest has none) but answers only for the table's own shop and only for a key
 * shaped like a dish photo.
 *
 * <p>Keys are built by the server from the signed-in shop and a random id (see {@code
 * BrandingAssetKeys}), never from client input.
 */
public interface ShopAssetStore {

  /** Stores the bytes under the key, replacing anything already there. */
  void put(String key, byte[] bytes, String contentType);

  /** The stored file, or empty when nothing is stored under the key. */
  Optional<StoredAsset> get(String key);

  /** Removes the file; nothing happens when the key is not there. */
  void delete(String key);
}
