package com.inventory.product.assets;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;

/**
 * One real put / get / delete against an S3-compatible server (MinIO in a throwaway container, or
 * a test R2 bucket), through the same client settings production uses. Skipped unless
 * {@code -Dstockkart.test.s3.endpoint=…} is given, with {@code stockkart.test.s3.access-key},
 * {@code stockkart.test.s3.secret-key} and {@code stockkart.test.s3.bucket}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.s3.endpoint", matches = ".+")
class R2ShopAssetStoreIT {

  @Test
  void putGetDeleteRoundTrip() {
    R2Settings settings =
        new R2Settings(
            System.getProperty("stockkart.test.s3.endpoint"),
            System.getProperty("stockkart.test.s3.access-key"),
            System.getProperty("stockkart.test.s3.secret-key"),
            System.getProperty("stockkart.test.s3.bucket"));
    S3Client client = ShopAssetStoreConfig.r2Client(settings);
    try (R2ShopAssetStore store = new R2ShopAssetStore(client, settings.bucket())) {
      try {
        client.createBucket(b -> b.bucket(settings.bucket()));
      } catch (BucketAlreadyOwnedByYouException e) {
        // a rerun against the same server
      }
      String key = "shops/it-shop/invoice/logo-" + UUID.randomUUID() + ".png";
      byte[] bytes = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

      assertThat(store.get(key)).as("before put").isEmpty();

      store.put(key, bytes, "image/png");
      StoredAsset read = store.get(key).orElseThrow();
      assertThat(read.bytes()).isEqualTo(bytes);
      assertThat(read.contentType()).isEqualTo("image/png");

      store.delete(key);
      assertThat(store.get(key)).as("after delete").isEmpty();
      store.delete(key); // a missing key is not an error
    }
  }
}
