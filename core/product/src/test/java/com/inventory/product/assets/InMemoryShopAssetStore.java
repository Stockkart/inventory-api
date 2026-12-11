package com.inventory.product.assets;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** In-memory {@link ShopAssetStore} for service tests. */
public class InMemoryShopAssetStore implements ShopAssetStore {

  private final Map<String, StoredAsset> objects = new LinkedHashMap<>();

  @Override
  public void put(String key, byte[] bytes, String contentType) {
    objects.put(key, new StoredAsset(bytes, contentType));
  }

  @Override
  public Optional<StoredAsset> get(String key) {
    return Optional.ofNullable(objects.get(key));
  }

  @Override
  public void delete(String key) {
    objects.remove(key);
  }

  public Map<String, StoredAsset> objects() {
    return objects;
  }
}
