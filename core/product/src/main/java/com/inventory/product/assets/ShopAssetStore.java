package com.inventory.product.assets;

import java.util.Optional;

/**
 * Private storage for a shop's files (invoice logo, signature, watermark). Exactly one
 * implementation is active, chosen by {@code assets.store}: the database (default) or a
 * Cloudflare R2 bucket. Nothing stored here has a public URL; the bytes leave only through an
 * authenticated endpoint.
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
