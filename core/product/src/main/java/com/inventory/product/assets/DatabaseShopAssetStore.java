package com.inventory.product.assets;

import com.inventory.product.domain.model.ShopAssetBlob;
import com.inventory.product.domain.repository.ShopAssetBlobRepository;
import java.time.Instant;
import java.util.Optional;

/**
 * Keeps shop files in the {@code shop_asset_blobs} collection, one document per key. The default
 * store ({@code assets.store=database}); created by {@link ShopAssetStoreConfig}.
 */
public class DatabaseShopAssetStore implements ShopAssetStore {

  private final ShopAssetBlobRepository repository;

  public DatabaseShopAssetStore(ShopAssetBlobRepository repository) {
    this.repository = repository;
  }

  @Override
  public void put(String key, byte[] bytes, String contentType) {
    repository.save(new ShopAssetBlob(key, bytes, contentType, Instant.now()));
  }

  @Override
  public Optional<StoredAsset> get(String key) {
    return repository
        .findById(key)
        .filter(blob -> blob.getBytes() != null)
        .map(blob -> new StoredAsset(blob.getBytes(), blob.getContentType()));
  }

  @Override
  public void delete(String key) {
    repository.deleteById(key);
  }
}
