package com.inventory.product.branding;

import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.github.benmanes.caffeine.cache.Ticker;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.assets.InMemoryShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * What each printer gets, how often the image store is asked (once per image, then not for ten
 * minutes), and that a bill still prints, without images, when the store is down.
 */
class ShopBrandingServiceTest {

  private static final String SHOP = "shop-1";
  private static final String LOGO_KEY = "shops/shop-1/invoice/logo-1.png";
  private static final String SIGNATURE_KEY = "shops/shop-1/invoice/signature-1.png";
  private static final String WATERMARK_KEY = "shops/shop-1/invoice/watermark-1.png";

  private static final byte[] LOGO_BYTES = png(flat(600, 300, true, 0x1050A0));
  private static final byte[] SIGNATURE_BYTES = png(flat(500, 200, true, 0x000000));
  private static final byte[] WATERMARK_BYTES = png(flat(800, 800, false, 0x206020));

  private final AtomicLong nanos = new AtomicLong();
  private final Ticker ticker = nanos::get;
  private final MetricsWrapper metrics = mock(MetricsWrapper.class);
  private InMemoryShopAssetStore store;
  private ShopBrandingService service;

  @BeforeEach
  void setUp() {
    store = spy(new InMemoryShopAssetStore());
    store.put(LOGO_KEY, LOGO_BYTES, "image/png");
    store.put(SIGNATURE_KEY, SIGNATURE_BYTES, "image/png");
    store.put(WATERMARK_KEY, WATERMARK_BYTES, "image/png");
    clearInvocations(store);
    service = new ShopBrandingService(store, metrics, ticker);
  }

  private void pass(Duration time) {
    nanos.addAndGet(time.toNanos());
  }

  /** A shop with all three images uploaded and switched on. */
  private static ShopInvoiceSettingsDocument settings() {
    ShopInvoiceSettingsDocument doc = InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    InvoiceBranding branding = new InvoiceBranding();
    InvoiceBranding.Logo logo = new InvoiceBranding.Logo();
    fill(logo, LOGO_KEY, 600, 300);
    logo.setPosition("RIGHT");
    logo.setSize("LARGE");
    InvoiceBranding.Signature signature = new InvoiceBranding.Signature();
    fill(signature, SIGNATURE_KEY, 500, 200);
    signature.setSize("SMALL");
    InvoiceBranding.Watermark watermark = new InvoiceBranding.Watermark();
    fill(watermark, WATERMARK_KEY, 800, 800);
    branding.setLogo(logo);
    branding.setSignature(signature);
    branding.setWatermark(watermark);
    doc.setBranding(branding);
    return doc;
  }

  private static void fill(InvoiceBranding.Part part, String key, int width, int height) {
    part.setAssetKey(key);
    part.setContentType("image/png");
    part.setWidth(width);
    part.setHeight(height);
    part.setEnabled(true);
  }

  private static String dataUri(byte[] bytes) {
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);
  }

  private static BufferedImage decode(InvoiceBrandingView.Image image) throws IOException {
    String base64 = image.dataUri().substring(image.dataUri().indexOf(',') + 1);
    return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
  }

  // --- what each printer gets ---

  @Test
  void a4GetsLogoSignatureAndWatermarkWithTheShopsChoices() throws IOException {
    InvoiceBrandingView view = service.forPrint(settings(), "NORMAL");

    assertThat(view.logo()).isEqualTo(new InvoiceBrandingView.Image(dataUri(LOGO_BYTES), 600, 300));
    assertThat(view.logoPosition()).isEqualTo("RIGHT");
    assertThat(view.logoSize()).isEqualTo("LARGE");
    assertThat(view.signature()).isEqualTo(new InvoiceBrandingView.Image(dataUri(SIGNATURE_BYTES), 500, 200));
    assertThat(view.signatureSize()).isEqualTo("SMALL");
    // the watermark is not the stored picture: it is made smaller and faded (LIGHT: 8 in 100)
    assertThat(view.watermark().widthPx()).isEqualTo(600);
    assertThat(view.watermark().heightPx()).isEqualTo(600);
    assertThat(decode(view.watermark()).getRGB(300, 300) >>> 24).isBetween(19, 21);
  }

  @Test
  void aBlankPrinterTypeMeansA4() {
    assertThat(service.forPrint(settings(), null).watermark()).isNotNull();
    assertThat(service.forPrint(settings(), " ").signature()).isNotNull();
  }

  @Test
  void thermalGetsTheLogoOnlyInBlackAndWhiteAndReadsNothingElse() throws IOException {
    InvoiceBrandingView view = service.forPrint(settings(), "THERMAL_3INCH");

    assertThat(view.signature()).isNull();
    assertThat(view.watermark()).isNull();
    assertThat(view.logoPosition()).isEqualTo("RIGHT");
    assertThat(view.logoSize()).isEqualTo("LARGE");
    BufferedImage logo = decode(view.logo());
    assertThat(logo.getWidth()).isEqualTo(600);
    // left half was see-through: paper; right half dark blue: ink
    assertThat(logo.getRGB(100, 150) & 0xFFFFFF).isEqualTo(0xFFFFFF);
    assertThat(logo.getRGB(500, 150) & 0xFFFFFF).isEqualTo(0x000000);
    verify(store, times(1)).get(anyString());
    verify(store).get(LOGO_KEY);
  }

  @Test
  void dotMatrixGetsNothingAndNeverAsksTheStore() {
    assertThat(service.forPrint(settings(), "DOT_MATRIX")).isNull();
    assertThat(service.forPrint(settings(), "dot_matrix")).isNull();

    verifyNoInteractions(store);
  }

  @Test
  void aShopWithNoImagesGetsNothingAndNeverAsksTheStore() {
    ShopInvoiceSettingsDocument none = InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    ShopInvoiceSettingsDocument choicesOnly = InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    InvoiceBranding branding = new InvoiceBranding();
    branding.setLogo(new InvoiceBranding.Logo());
    choicesOnly.setBranding(branding);

    assertThat(service.forPrint(none, "NORMAL")).isNull();
    assertThat(service.forPrint(choicesOnly, "NORMAL")).isNull();
    assertThat(service.forPrint(null, "NORMAL")).isNull();
    verifyNoInteractions(store);
  }

  @Test
  void anImageThatIsSwitchedOffIsNotPrintedAndNotRead() {
    ShopInvoiceSettingsDocument settings = settings();
    settings.getBranding().getSignature().setEnabled(false);
    settings.getBranding().getWatermark().setEnabled(false);

    InvoiceBrandingView view = service.forPrint(settings, "NORMAL");

    assertThat(view.logo()).isNotNull();
    assertThat(view.signature()).isNull();
    assertThat(view.signatureSize()).isNull();
    assertThat(view.watermark()).isNull();
    verify(store, times(1)).get(anyString());
  }

  @Test
  void allSwitchedOffIsNothing() {
    ShopInvoiceSettingsDocument settings = settings();
    settings.getBranding().getLogo().setEnabled(false);
    settings.getBranding().getSignature().setEnabled(false);
    settings.getBranding().getWatermark().setEnabled(false);

    assertThat(service.forPrint(settings, "NORMAL")).isNull();
    verifyNoInteractions(store);
  }

  @Test
  void anImageOutsideTheShopsFolderOrOfAnotherTypeIsNeverRead() {
    ShopInvoiceSettingsDocument settings = settings();
    store.put("shops/shop-2/invoice/logo-9.png", LOGO_BYTES, "image/png");
    clearInvocations(store);
    settings.getBranding().getLogo().setAssetKey("shops/shop-2/invoice/logo-9.png");
    settings.getBranding().getSignature().setContentType("image/svg+xml");
    settings.getBranding().getWatermark().setEnabled(false);

    assertThat(service.forPrint(settings, "NORMAL")).isNull();
    verifyNoInteractions(store);
  }

  // --- watermark choices ---

  @ParameterizedTest
  @CsvSource({"LIGHT, 20", "MEDIUM, 36", "STRONG, 56"})
  void theWatermarkIsFadedAsTheShopChose(String fade, int alphaOf255) throws IOException {
    ShopInvoiceSettingsDocument settings = settings();
    settings.getBranding().getWatermark().setFade(fade);

    BufferedImage watermark = decode(service.forPrint(settings, "NORMAL").watermark());

    assertThat(watermark.getRGB(300, 300) >>> 24).isBetween(alphaOf255 - 1, alphaOf255 + 1);
  }

  @Test
  void aDiagonalWatermarkIsTurnedAndAnUnknownChoiceFallsBackToCentredAndLight() throws IOException {
    ShopInvoiceSettingsDocument diagonal = settings();
    diagonal.getBranding().getWatermark().setPlacement("DIAGONAL");
    ShopInvoiceSettingsDocument unknown = settings();
    unknown.getBranding().getWatermark().setPlacement("UPSIDE_DOWN");
    unknown.getBranding().getWatermark().setFade(null);

    InvoiceBrandingView.Image turned = service.forPrint(diagonal, "NORMAL").watermark();
    InvoiceBrandingView.Image fallback = service.forPrint(unknown, "NORMAL").watermark();

    // a 600 px square turned 30 degrees needs 600 (cos30 + sin30) = 820 px
    assertThat(turned.widthPx()).isEqualTo(820);
    assertThat(turned.heightPx()).isEqualTo(820);
    assertThat(decode(turned).getRGB(5, 5) >>> 24).isZero();
    assertThat(fallback.widthPx()).isEqualTo(600);
    assertThat(decode(fallback).getRGB(300, 300) >>> 24).isBetween(19, 21);
  }

  // --- how often the store is asked ---

  @Test
  void theFirstPrintReadsEachImageOnceAndTheNextPrintsReadNothing() {
    InvoiceBrandingView first = service.forPrint(settings(), "NORMAL");
    verify(store, times(3)).get(anyString());
    clearInvocations(store);

    InvoiceBrandingView second = service.forPrint(settings(), "NORMAL");
    InvoiceBrandingView third = service.forPrint(settings(), "NORMAL");

    verifyNoInteractions(store);
    assertThat(second).isEqualTo(first);
    assertThat(third).isEqualTo(first);
  }

  @Test
  void anImageIsReadAgainAfterTenMinutes() {
    service.forPrint(settings(), "NORMAL");
    pass(Duration.ofMinutes(9).plusSeconds(59));
    clearInvocations(store);
    service.forPrint(settings(), "NORMAL");
    verifyNoInteractions(store);

    pass(Duration.ofSeconds(2));
    service.forPrint(settings(), "NORMAL");

    verify(store, times(3)).get(anyString());
  }

  @Test
  void eachWayOfShowingAnImageIsKeptOnItsOwn() {
    service.forPrint(settings(), "NORMAL");
    clearInvocations(store);

    // the thermal logo and another fade are new pictures: one read each
    service.forPrint(settings(), "THERMAL_3INCH");
    ShopInvoiceSettingsDocument stronger = settings();
    stronger.getBranding().getWatermark().setFade("STRONG");
    service.forPrint(stronger, "NORMAL");
    verify(store, times(1)).get(LOGO_KEY);
    verify(store, times(1)).get(WATERMARK_KEY);
    verify(store, never()).get(SIGNATURE_KEY);
    clearInvocations(store);

    service.forPrint(settings(), "THERMAL_3INCH");
    service.forPrint(stronger, "NORMAL");
    verifyNoInteractions(store);
  }

  @Test
  void aNewUploadHasANewKeySoItIsReadAndTheOldOneIsNotServed() {
    service.forPrint(settings(), "NORMAL");
    byte[] newLogo = png(flat(300, 300, false, 0x990000));
    store.put("shops/shop-1/invoice/logo-2.png", newLogo, "image/png");
    ShopInvoiceSettingsDocument settings = settings();
    settings.getBranding().getLogo().setAssetKey("shops/shop-1/invoice/logo-2.png");
    settings.getBranding().getLogo().setWidth(300);

    InvoiceBrandingView view = service.forPrint(settings, "NORMAL");

    assertThat(view.logo()).isEqualTo(new InvoiceBrandingView.Image(dataUri(newLogo), 300, 300));
  }

  // --- the store is missing an image, or is down ---

  @Test
  void anImageTheStoreDoesNotHaveIsLeftOutAndNotAskedForAgain() {
    store.delete(SIGNATURE_KEY);
    clearInvocations(store);

    InvoiceBrandingView view = service.forPrint(settings(), "NORMAL");

    assertThat(view.logo()).isNotNull();
    assertThat(view.signature()).isNull();
    assertThat(view.watermark()).isNotNull();
    clearInvocations(store);
    assertThat(service.forPrint(settings(), "NORMAL").signature()).isNull();
    verifyNoInteractions(store);
    verify(metrics).record(ProductMetricsConstants.BRANDING_IMAGE_LOADS, 1, "module", "product", "outcome", "missing");
  }

  @Test
  void storedBytesThatCannotBeReadAsAnImageAreLeftOut() {
    store.put(WATERMARK_KEY, new byte[] {1, 2, 3}, "image/png");
    clearInvocations(store);

    InvoiceBrandingView view = service.forPrint(settings(), "NORMAL");

    assertThat(view.logo()).isNotNull();
    assertThat(view.watermark()).isNull();
  }

  @Test
  void whenTheStoreIsDownTheBillPrintsWithoutImagesAndTheStoreIsLeftAloneForAMinute() {
    doThrow(new DataAccessResourceFailureException("connection refused")).when(store).get(anyString());

    // no exception reaches the print, and the first failure ends the asking for this bill
    assertThat(service.forPrint(settings(), "NORMAL")).isNull();
    verify(store, times(1)).get(anyString());
    clearInvocations(store);

    pass(Duration.ofSeconds(59));
    assertThat(service.forPrint(settings(), "NORMAL")).isNull();
    assertThat(service.forPrint(settings(), "THERMAL_3INCH")).isNull();
    verifyNoInteractions(store);
    verify(metrics, times(1))
        .record(ProductMetricsConstants.BRANDING_IMAGE_LOADS, 1, "module", "product", "outcome", "failed");
  }

  @Test
  void afterAMinuteTheStoreIsAskedAgainAndImagesComeBack() {
    doThrow(new DataAccessResourceFailureException("connection refused")).when(store).get(anyString());
    service.forPrint(settings(), "NORMAL");
    doReturn(Optional.of(new StoredAsset(LOGO_BYTES, "image/png"))).when(store).get(LOGO_KEY);
    doReturn(Optional.of(new StoredAsset(SIGNATURE_BYTES, "image/png"))).when(store).get(SIGNATURE_KEY);
    doReturn(Optional.of(new StoredAsset(WATERMARK_BYTES, "image/png"))).when(store).get(WATERMARK_KEY);

    pass(Duration.ofSeconds(61));
    InvoiceBrandingView view = service.forPrint(settings(), "NORMAL");

    assertThat(view.logo()).isNotNull();
    assertThat(view.signature()).isNotNull();
    assertThat(view.watermark()).isNotNull();
  }

  @Test
  void imagesAlreadyInMemoryStillPrintWhileTheStoreIsDown() {
    service.forPrint(settings(), "THERMAL_3INCH");
    InvoiceBrandingView before = service.forPrint(settings(), "NORMAL");
    doThrow(new DataAccessResourceFailureException("connection refused")).when(store).get(anyString());
    clearInvocations(store);

    // A4 images are all in memory; a new watermark fade is not, and fails
    InvoiceBrandingView same = service.forPrint(settings(), "NORMAL");
    ShopInvoiceSettingsDocument stronger = settings();
    stronger.getBranding().getWatermark().setFade("STRONG");
    InvoiceBrandingView partly = service.forPrint(stronger, "NORMAL");

    assertThat(same).isEqualTo(before);
    assertThat(partly.logo()).isEqualTo(before.logo());
    assertThat(partly.signature()).isEqualTo(before.signature());
    assertThat(partly.watermark()).isNull();
    verify(store, times(1)).get(anyString());
  }

  @Test
  void aReadFromTheStoreIsCountedAndAPrintFromMemoryIsNot() {
    service.forPrint(settings(), "NORMAL");
    service.forPrint(settings(), "NORMAL");

    verify(metrics, times(3))
        .record(ProductMetricsConstants.BRANDING_IMAGE_LOADS, 1, "module", "product", "outcome", "loaded");
  }

  @Test
  void worksWithoutMetrics() {
    ShopBrandingService plain = new ShopBrandingService(store, null);

    assertThat(plain.forPrint(settings(), "NORMAL").logo()).isNotNull();
  }
}
