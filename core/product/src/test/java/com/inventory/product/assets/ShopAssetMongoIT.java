package com.inventory.product.assets;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.ShopAssetBlobRepository;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.Set;
import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * The database asset store and the {@code branding} part of the invoice settings against a real
 * MongoDB: what is written is what is read back, and only the expected fields are stored.
 *
 * <p>Runs only when {@code -Dstockkart.test.mongo.uri=…} is set (a throwaway database, see {@code
 * InventorySearchEngineIT}).
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class ShopAssetMongoIT {

  private static MongoClient client;
  private static MongoTemplate template;
  private static MongoRepositoryFactory repositories;

  @BeforeAll
  static void connect() {
    ConnectionString uri = new ConnectionString(System.getProperty("stockkart.test.mongo.uri"));
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, uri.getDatabase() != null ? uri.getDatabase() : "stockkart_test");
    repositories = new MongoRepositoryFactory(template);
    template.dropCollection("shop_asset_blobs");
    template.dropCollection("shop_invoice_settings");
  }

  @AfterAll
  static void close() {
    if (client != null) {
      template.dropCollection("shop_asset_blobs");
      template.dropCollection("shop_invoice_settings");
      client.close();
    }
  }

  @Test
  void theDatabaseStorePutsGetsAndDeletesOneDocumentPerKey() {
    DatabaseShopAssetStore store =
        new DatabaseShopAssetStore(repositories.getRepository(ShopAssetBlobRepository.class));
    String key = "shops/it-shop/invoice/logo-11111111-2222-3333-4444-555555555555.png";
    byte[] bytes = {(byte) 0x89, 'P', 'N', 'G', 0, 1, 2, (byte) 0xFF};

    assertThat(store.get(key)).isEmpty();
    store.put(key, bytes, "image/png");
    store.put(key, bytes, "image/png"); // replaces, never a second document

    StoredAsset read = store.get(key).orElseThrow();
    assertThat(read.bytes()).isEqualTo(bytes);
    assertThat(read.contentType()).isEqualTo("image/png");
    assertThat(template.getCollection("shop_asset_blobs").countDocuments()).isEqualTo(1);
    Document raw = template.getCollection("shop_asset_blobs").find().first();
    assertThat(raw.getString("_id")).isEqualTo(key);
    assertThat(raw.get("bytes")).isInstanceOf(Binary.class);
    assertThat(raw.keySet()).containsExactlyInAnyOrder("_id", "bytes", "contentType", "createdAt", "_class");

    store.delete(key);
    store.delete(key); // a missing key is not an error
    assertThat(store.get(key)).isEmpty();
    assertThat(template.getCollection("shop_asset_blobs").countDocuments()).isZero();
  }

  @Test
  void brandingIsStoredInsideTheSettingsAndReadBackUnchanged() {
    ShopInvoiceSettingsRepository settings = repositories.getRepository(ShopInvoiceSettingsRepository.class);
    ShopInvoiceSettingsDocument doc = InvoiceSettingsDefaults.unsavedDefaults("it-shop-branding");
    InvoiceBranding branding = new InvoiceBranding();
    InvoiceBranding.Logo logo = new InvoiceBranding.Logo();
    logo.setAssetKey("shops/it-shop-branding/invoice/logo-11111111-2222-3333-4444-555555555555.png");
    logo.setContentType("image/png");
    logo.setWidth(600);
    logo.setHeight(240);
    logo.setBytes(41234);
    logo.setUpdatedAt(Instant.parse("2026-12-10T10:00:00.123Z"));
    logo.setEnabled(false);
    logo.setPosition("RIGHT");
    logo.setSize("LARGE");
    branding.setLogo(logo);
    InvoiceBranding.Watermark watermark = new InvoiceBranding.Watermark();
    watermark.setPlacement("DIAGONAL");
    branding.setWatermark(watermark);
    doc.setBranding(branding);

    settings.save(doc);
    ShopInvoiceSettingsDocument read = settings.findByShopId("it-shop-branding").orElseThrow();

    assertThat(read.getBranding()).isEqualTo(branding);
    assertThat(read.getBranding().getLogo()).isInstanceOf(InvoiceBranding.Logo.class);
    assertThat(read.getBranding().getSignature()).isNull();
    assertThat(read.getBranding().getWatermark().isEnabled()).isTrue();
    assertThat(read.getBranding().getWatermark().getFade()).isEqualTo("LIGHT");

    Document raw =
        template.getCollection("shop_invoice_settings").find(new Document("shopId", "it-shop-branding")).first();
    Document rawBranding = raw.get("branding", Document.class);
    assertThat(rawBranding.keySet()).isEqualTo(Set.of("logo", "watermark"));
    assertThat(rawBranding.get("logo", Document.class).keySet())
        .containsExactlyInAnyOrder(
            "assetKey", "contentType", "width", "height", "bytes", "updatedAt", "enabled", "position", "size");
    assertThat(rawBranding.get("logo", Document.class).getString("position")).isEqualTo("RIGHT");
  }

  @Test
  void settingsSavedBeforeBrandingExistedReadWithNoBranding() {
    template
        .getCollection("shop_invoice_settings")
        .insertOne(
            new Document("shopId", "it-shop-old")
                .append("defaultPrinterType", "NORMAL")
                .append("footerNote", "Thank you"));
    ShopInvoiceSettingsRepository settings = repositories.getRepository(ShopInvoiceSettingsRepository.class);

    ShopInvoiceSettingsDocument read = settings.findByShopId("it-shop-old").orElseThrow();

    assertThat(read.getBranding()).isNull();
    assertThat(read.getFooterNote()).isEqualTo("Thank you");

    // a part saved with an image but without choices (hand-written) falls back to the field defaults
    template
        .getCollection("shop_invoice_settings")
        .insertOne(
            new Document("shopId", "it-shop-partial")
                .append(
                    "branding",
                    new Document("logo", new Document("assetKey", "shops/it-shop-partial/invoice/logo-x.png"))));
    InvoiceBranding.Logo logo = settings.findByShopId("it-shop-partial").orElseThrow().getBranding().getLogo();
    assertThat(logo.isEnabled()).isTrue();
    assertThat(logo.getPosition()).isEqualTo("LEFT");
    assertThat(logo.getSize()).isEqualTo("MEDIUM");
  }
}
