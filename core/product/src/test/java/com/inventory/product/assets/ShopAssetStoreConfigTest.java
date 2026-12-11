package com.inventory.product.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.inventory.product.domain.repository.ShopAssetBlobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Which store is picked, and the refusal to start with a half-configured R2. */
class ShopAssetStoreConfigTest {

  private static final String ENDPOINT = "https://account-id.r2.cloudflarestorage.com";
  private static final String KEY_ID = "test-key-id-not-real";
  private static final String SECRET = "test-secret-not-real";
  private static final String BUCKET = "shop-assets-test";

  private final ShopAssetBlobRepository repository = mock(ShopAssetBlobRepository.class);

  @Test
  void theDatabaseStoreIsTheDefault() {
    for (String store : new String[] {"database", "DATABASE", " database ", "", null}) {
      assertThat(ShopAssetStoreConfig.select(store, "", "", "", "", repository))
          .as("assets.store=" + store)
          .isInstanceOf(DatabaseShopAssetStore.class);
    }
  }

  @Test
  void r2IsPickedWhenAllFourSettingsAreThere() {
    ShopAssetStore store =
        ShopAssetStoreConfig.select("r2", ENDPOINT, KEY_ID, SECRET, BUCKET, repository);

    assertThat(store).isInstanceOf(R2ShopAssetStore.class);
    ((R2ShopAssetStore) store).close();
  }

  @Test
  void r2WithABlankSettingRefusesToStartAndNamesIt() {
    assertMissing("", KEY_ID, SECRET, BUCKET, "R2_ENDPOINT");
    assertMissing(ENDPOINT, " ", SECRET, BUCKET, "R2_ACCESS_KEY_ID");
    assertMissing(ENDPOINT, KEY_ID, null, BUCKET, "R2_SECRET_ACCESS_KEY");
    assertMissing(ENDPOINT, KEY_ID, SECRET, "", "R2_BUCKET");
  }

  @Test
  void everyMissingSettingIsNamedAtOnce() {
    assertThatThrownBy(() -> ShopAssetStoreConfig.select("r2", "", "", "", "", repository))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("R2_ENDPOINT")
        .hasMessageContaining("R2_ACCESS_KEY_ID")
        .hasMessageContaining("R2_SECRET_ACCESS_KEY")
        .hasMessageContaining("R2_BUCKET");
  }

  @Test
  void theRefusalNeverContainsAValue() {
    assertThatThrownBy(() -> new R2Settings(ENDPOINT, KEY_ID, SECRET, ""))
        .isInstanceOf(IllegalStateException.class)
        .satisfies(
            e ->
                assertThat(e.getMessage())
                    .doesNotContain(KEY_ID)
                    .doesNotContain(SECRET)
                    .doesNotContain(ENDPOINT));
    assertThatThrownBy(() -> new R2Settings("ftp://" + SECRET, KEY_ID, SECRET, BUCKET))
        .isInstanceOf(IllegalStateException.class)
        .satisfies(e -> assertThat(e.getMessage()).doesNotContain(SECRET).doesNotContain(KEY_ID));
  }

  @Test
  void theSettingsDoNotPrintTheCredentials() {
    R2Settings settings = new R2Settings(ENDPOINT, KEY_ID, SECRET, BUCKET);

    assertThat(settings.toString()).doesNotContain(KEY_ID).doesNotContain(SECRET);
  }

  @Test
  void theEndpointMustBeHttpsUnlessItIsThisMachine() {
    assertThatThrownBy(() -> new R2Settings("http://storage.example.com", KEY_ID, SECRET, BUCKET))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("R2_ENDPOINT");
    assertThatThrownBy(() -> new R2Settings("account-id.r2.cloudflarestorage.com", KEY_ID, SECRET, BUCKET))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("R2_ENDPOINT");
    assertThat(new R2Settings("http://127.0.0.1:9000", KEY_ID, SECRET, BUCKET).endpointUri().getPort())
        .isEqualTo(9000);
  }

  @Test
  void anUnknownStoreRefusesToStart() {
    assertThatThrownBy(() -> ShopAssetStoreConfig.select("s3", ENDPOINT, KEY_ID, SECRET, BUCKET, repository))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("assets.store");
  }

  // ---- as the application starts it: properties bound through @Value ----

  private final ApplicationContextRunner application =
      new ApplicationContextRunner()
          .withUserConfiguration(ShopAssetStoreConfig.class)
          .withBean(ShopAssetBlobRepository.class, () -> repository);

  @Test
  void withNoSettingsTheApplicationStartsWithExactlyOneStoreTheDatabase() {
    application.run(
        context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(ShopAssetStore.class);
          assertThat(context.getBean(ShopAssetStore.class)).isInstanceOf(DatabaseShopAssetStore.class);
        });
    // the shipped defaults: ASSETS_STORE unset or empty, R2_* empty
    application
        .withPropertyValues(
            "assets.store=", "r2.endpoint=", "r2.access-key-id=", "r2.secret-access-key=", "r2.bucket=")
        .run(context -> assertThat(context.getBean(ShopAssetStore.class)).isInstanceOf(DatabaseShopAssetStore.class));
  }

  @Test
  void withR2FullySetTheApplicationStartsWithExactlyOneStoreR2() {
    application
        .withPropertyValues(
            "assets.store=r2",
            "r2.endpoint=" + ENDPOINT,
            "r2.access-key-id=" + KEY_ID,
            "r2.secret-access-key=" + SECRET,
            "r2.bucket=" + BUCKET)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).hasSingleBean(ShopAssetStore.class);
              assertThat(context.getBean(ShopAssetStore.class)).isInstanceOf(R2ShopAssetStore.class);
            });
  }

  @Test
  void withR2AndAMissingSettingTheApplicationFailsAtStartupNamingIt() {
    application
        .withPropertyValues(
            "assets.store=r2",
            "r2.endpoint=" + ENDPOINT,
            "r2.access-key-id=" + KEY_ID,
            "r2.secret-access-key=" + SECRET,
            "r2.bucket=")
        .run(
            context -> {
              assertThat(context).hasFailed();
              Throwable root = context.getStartupFailure();
              StringBuilder messages = new StringBuilder();
              for (Throwable t = root; t != null; t = t.getCause()) {
                messages.append(t.getMessage()).append('\n');
                root = t;
              }
              assertThat(root).isInstanceOf(IllegalStateException.class).hasMessageContaining("R2_BUCKET");
              assertThat(messages.toString()).doesNotContain(SECRET).doesNotContain(KEY_ID);
            });
  }

  private void assertMissing(
      String endpoint, String keyId, String secret, String bucket, String name) {
    assertThatThrownBy(() -> ShopAssetStoreConfig.select("r2", endpoint, keyId, secret, bucket, repository))
        .as(name)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(name)
        .hasMessageContaining("assets.store=r2");
    assertThatThrownBy(() -> new R2Settings(endpoint, keyId, secret, bucket))
        .as(name)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(name);
  }
}
