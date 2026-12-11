package com.inventory.product.assets;

/**
 * A stored file as read back from a {@link ShopAssetStore}.
 *
 * @param bytes the file
 * @param contentType the type it was stored with
 */
public record StoredAsset(byte[] bytes, String contentType) {}
