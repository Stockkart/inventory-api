package com.inventory.product.branding;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingChoices.Fade;
import com.inventory.product.branding.BrandingChoices.Placement;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * A shop's logo, signature and watermark, ready for one print.
 *
 * <ul>
 *   <li>A4: logo, signature and watermark (the watermark faded and turned as the shop chose);
 *   <li>3-inch thermal: the logo only, in black and white;
 *   <li>dot matrix: nothing.
 * </ul>
 *
 * <p>Printing must never wait on the image store or fail because of it. Each prepared image is
 * kept in memory for ten minutes, so a shop that is billing reads the store once per image and
 * then not at all. When the store cannot be reached the bill prints without images, and the store
 * is left alone for a minute so the bills that follow do not each wait for it.
 *
 * <p>A stored image never changes: an upload gets a new key. So an entry here can be out of date
 * only by being unused, and nothing has to be evicted when a shop replaces or removes an image.
 *
 * <p>Per-instance state: listed in the engineering handbook's IN_MEMORY_STATE.md.
 */
@Slf4j
@Service
public class ShopBrandingService {

  /** How long a prepared image is kept. */
  static final Duration KEEP = Duration.ofMinutes(10);

  /** Upper bound of what is kept: the characters of all data URIs together (about 16 MB). */
  static final long MAX_KEPT_CHARS = 16L * 1024 * 1024;

  /** After the store fails, how long bills print without asking it again. */
  static final Duration PAUSE_AFTER_FAILURE = Duration.ofSeconds(60);

  /** An image that is not in the store (or cannot be read): remembered, so it is not asked for again. */
  private static final Prepared ABSENT = new Prepared(null);

  private record Prepared(InvoiceBrandingView.Image image) {}

  private final ShopAssetStore store;
  private final MetricsWrapper metrics;
  private final Ticker ticker;
  private final Cache<String, Prepared> prepared;

  /** {@link Ticker} time until which the store is not asked; 0 when it is healthy. */
  private volatile long pausedUntilNanos;

  private volatile boolean paused;

  @Autowired
  public ShopBrandingService(
      ShopAssetStore store, @Autowired(required = false) MetricsWrapper metrics) {
    this(store, metrics, Ticker.systemTicker());
  }

  ShopBrandingService(ShopAssetStore store, MetricsWrapper metrics, Ticker ticker) {
    this.store = store;
    this.metrics = metrics;
    this.ticker = ticker;
    this.prepared =
        Caffeine.newBuilder()
            .ticker(ticker)
            .expireAfterWrite(KEEP)
            .maximumWeight(MAX_KEPT_CHARS)
            .weigher(
                (String key, Prepared value) ->
                    value.image() == null ? 1 : value.image().dataUri().length())
            .build();
  }

  /**
   * What to print for this shop on this printer.
   *
   * @param settings the shop's invoice settings (saved, or the unsaved draft of a preview)
   * @param printerType {@code NORMAL}, {@code THERMAL_3INCH}, {@code THERMAL_2INCH} or {@code
   *     DOT_MATRIX}; blank means A4
   * @return the images, or {@code null} when there is nothing to print: no image uploaded, all
   *     switched off, a dot matrix printer, or the image store unreachable
   */
  public InvoiceBrandingView forPrint(ShopInvoiceSettingsDocument settings, String printerType) {
    PrinterType printer = PrinterType.from(printerType);
    if (settings == null || settings.getBranding() == null || printer == PrinterType.DOT_MATRIX) {
      return null;
    }
    InvoiceBranding branding = settings.getBranding();
    String shopId = settings.getShopId();
    boolean a4 = printer == PrinterType.NORMAL;

    InvoiceBranding.Logo logo = branding.getLogo();
    InvoiceBrandingView.Image logoImage = null;
    if (prints(logo, shopId)) {
      logoImage =
          a4
              ? image(logo, "plain", asStored(logo))
              : image(logo, "bw", stored -> BrandingPrintImages.blackAndWhite(stored.bytes()));
    }

    InvoiceBranding.Signature signature = branding.getSignature();
    InvoiceBrandingView.Image signatureImage = null;
    if (a4 && prints(signature, shopId)) {
      signatureImage = image(signature, "plain", asStored(signature));
    }

    InvoiceBranding.Watermark watermark = branding.getWatermark();
    InvoiceBrandingView.Image watermarkImage = null;
    if (a4 && prints(watermark, shopId)) {
      Placement placement =
          Placement.valueOf(
              BrandingChoices.storedOrDefault(
                  Placement.class, watermark.getPlacement(), BrandingChoices.DEFAULT_WATERMARK_PLACEMENT));
      Fade fade =
          Fade.valueOf(
              BrandingChoices.storedOrDefault(
                  Fade.class, watermark.getFade(), BrandingChoices.DEFAULT_WATERMARK_FADE));
      watermarkImage =
          image(
              watermark,
              "wm-" + placement + "-" + fade,
              stored -> BrandingPrintImages.watermark(stored.bytes(), placement, fade));
    }

    InvoiceBrandingView view =
        new InvoiceBrandingView(
            logoImage,
            logoImage != null ? logo.getPosition() : null,
            logoImage != null ? logo.getSize() : null,
            signatureImage,
            signatureImage != null ? signature.getSize() : null,
            watermarkImage);
    return view.isEmpty() ? null : view;
  }

  /**
   * An image is printed when it is uploaded, switched on, lies in this shop's own folder and is of
   * a type the upload writes. The last two hold for everything the upload stores; they are checked
   * again so that a settings document edited by hand cannot print another shop's file.
   */
  static boolean prints(InvoiceBranding.Part part, String shopId) {
    return InvoiceBrandingMapper.hasImage(part)
        && part.isEnabled()
        && BrandingAssetKeys.belongsToShop(part.getAssetKey(), shopId)
        && (BrandingImageIntake.PNG.equals(part.getContentType())
            || BrandingImageIntake.JPEG.equals(part.getContentType()));
  }

  /** The stored bytes as they are, with the type and size recorded at upload. */
  private static Function<StoredAsset, BrandingImage> asStored(InvoiceBranding.Part part) {
    return stored ->
        part.getWidth() == null || part.getHeight() == null || part.getWidth() < 1 || part.getHeight() < 1
            ? null
            : new BrandingImage(stored.bytes(), part.getContentType(), part.getWidth(), part.getHeight());
  }

  /**
   * The prepared image from memory, else read from the store (one call) and prepared. Two prints
   * that miss at the same moment share the one read.
   *
   * @return the image, or {@code null} when it cannot be printed now
   */
  private InvoiceBrandingView.Image image(
      InvoiceBranding.Part part, String variant, Function<StoredAsset, BrandingImage> prepare) {
    String key = part.getAssetKey();
    String cacheKey = key + "#" + variant;
    Prepared kept = prepared.getIfPresent(cacheKey);
    if (kept != null) {
      return kept.image();
    }
    if (storePaused()) {
      return null;
    }
    try {
      return prepared.get(cacheKey, ignored -> load(key, prepare)).image();
    } catch (RuntimeException e) {
      pauseStore(e);
      return null;
    }
  }

  private Prepared load(String key, Function<StoredAsset, BrandingImage> prepare) {
    Optional<StoredAsset> stored = store.get(key);
    BrandingImage image = stored.map(prepare).orElse(null);
    if (image == null) {
      // the settings name an image the store does not have, or one that cannot be read
      log.warn("Invoice image {} is {}; bills print without it", key, stored.isPresent() ? "unreadable" : "missing");
      count("missing");
      return ABSENT;
    }
    count("loaded");
    return new Prepared(
        new InvoiceBrandingView.Image(
            "data:" + image.contentType() + ";base64," + Base64.getEncoder().encodeToString(image.bytes()),
            image.width(),
            image.height()));
  }

  private boolean storePaused() {
    if (!paused) {
      return false;
    }
    if (ticker.read() - pausedUntilNanos < 0) {
      return true;
    }
    paused = false;
    return false;
  }

  private void pauseStore(RuntimeException e) {
    pausedUntilNanos = ticker.read() + PAUSE_AFTER_FAILURE.toNanos();
    paused = true;
    count("failed");
    // one line per pause, not one per bill
    log.warn(
        "Invoice image store unavailable ({}: {}); bills print without images for {} s",
        e.getClass().getSimpleName(),
        e.getMessage(),
        PAUSE_AFTER_FAILURE.toSeconds());
  }

  private void count(String outcome) {
    if (metrics != null) {
      metrics.record(
          ProductMetricsConstants.BRANDING_IMAGE_LOADS,
          1,
          "module",
          ProductMetricsConstants.MODULE,
          "outcome",
          outcome);
    }
  }
}
