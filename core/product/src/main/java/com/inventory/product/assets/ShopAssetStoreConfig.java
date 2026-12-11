package com.inventory.product.assets;

import com.inventory.product.domain.repository.ShopAssetBlobRepository;
import java.time.Duration;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

/**
 * Picks the one {@link ShopAssetStore}: {@code assets.store=database} (default) keeps files in
 * MongoDB, {@code assets.store=r2} in a Cloudflare R2 bucket. With {@code r2}, a missing
 * {@code R2_ENDPOINT}, {@code R2_ACCESS_KEY_ID}, {@code R2_SECRET_ACCESS_KEY} or {@code R2_BUCKET}
 * stops the application at startup with a message naming the setting. The key id and secret are
 * never logged.
 */
@Configuration
@Slf4j
public class ShopAssetStoreConfig {

  static final String DATABASE = "database";
  static final String R2 = "r2";

  /**
   * The whole call, retries included. A stored image is at most 100 KB, and a bill being printed
   * waits on this once when R2 is down (then prints without images), so it is kept short.
   */
  private static final Duration R2_CALL_TIMEOUT = Duration.ofSeconds(6);

  private static final Duration R2_ATTEMPT_TIMEOUT = Duration.ofSeconds(3);

  @Bean
  public ShopAssetStore shopAssetStore(
      @Value("${assets.store:database}") String store,
      @Value("${r2.endpoint:}") String endpoint,
      @Value("${r2.access-key-id:}") String accessKeyId,
      @Value("${r2.secret-access-key:}") String secretAccessKey,
      @Value("${r2.bucket:}") String bucket,
      ShopAssetBlobRepository blobRepository) {
    ShopAssetStore selected =
        select(store, endpoint, accessKeyId, secretAccessKey, bucket, blobRepository);
    log.info("Shop asset store: {}", selected instanceof R2ShopAssetStore ? R2 : DATABASE);
    return selected;
  }

  /**
   * @throws IllegalStateException when {@code store} is neither {@code database} nor {@code r2},
   *     or it is {@code r2} and an R2 setting is missing
   */
  static ShopAssetStore select(
      String store,
      String endpoint,
      String accessKeyId,
      String secretAccessKey,
      String bucket,
      ShopAssetBlobRepository blobRepository) {
    // an empty ASSETS_STORE= line in .env means "not chosen": the default
    String choice =
        store == null || store.isBlank() ? DATABASE : store.trim().toLowerCase(Locale.ROOT);
    switch (choice) {
      case DATABASE:
        return new DatabaseShopAssetStore(blobRepository);
      case R2:
        R2Settings settings = new R2Settings(endpoint, accessKeyId, secretAccessKey, bucket);
        return new R2ShopAssetStore(r2Client(settings), settings.bucket());
      default:
        throw new IllegalStateException("assets.store (ASSETS_STORE) must be database or r2");
    }
  }

  /** R2 speaks the S3 API at an account endpoint, region {@code auto}, path-style addressing. */
  static S3Client r2Client(R2Settings settings) {
    return S3Client.builder()
        .endpointOverride(settings.endpointUri())
        .region(Region.of("auto"))
        .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
        .credentialsProvider(
            StaticCredentialsProvider.create(
                AwsBasicCredentials.create(settings.accessKeyId(), settings.secretAccessKey())))
        .overrideConfiguration(
            config ->
                config.apiCallTimeout(R2_CALL_TIMEOUT).apiCallAttemptTimeout(R2_ATTEMPT_TIMEOUT))
        .build();
  }
}
