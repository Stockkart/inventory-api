package com.inventory.product.branding;

import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.port.ShopPrintBranding;
import com.inventory.product.assets.InMemoryShopAssetStore;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The bill's pictures as payslips get them (payslip-template T2). */
class ShopPrintBrandingImplTest {

  private static final String SHOP = "shop-1";
  private static final String LOGO_KEY = "shops/shop-1/invoice/logo-1.png";
  private static final String SIGNATURE_KEY = "shops/shop-1/invoice/signature-1.png";
  private static final String WATERMARK_KEY = "shops/shop-1/invoice/watermark-1.png";

  private final ShopInvoiceSettingsRepository repository = mock(ShopInvoiceSettingsRepository.class);
  private InMemoryShopAssetStore store;
  private ShopInvoiceSettingsDocument settings;
  private ShopPrintBranding branding;

  @BeforeEach
  void setUp() {
    store = spy(new InMemoryShopAssetStore());
    store.put(LOGO_KEY, png(flat(600, 300, false, 0x1050A0)), "image/png");
    store.put(SIGNATURE_KEY, png(flat(500, 200, true, 0)), "image/png");
    store.put(WATERMARK_KEY, png(flat(400, 400, false, 0x206020)), "image/png");
    clearInvocations(store);
    settings = InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    InvoiceBranding stored = new InvoiceBranding();
    InvoiceBranding.Logo logo = new InvoiceBranding.Logo();
    fill(logo, LOGO_KEY, 600, 300);
    logo.setPosition("RIGHT");
    InvoiceBranding.Signature signature = new InvoiceBranding.Signature();
    fill(signature, SIGNATURE_KEY, 500, 200);
    InvoiceBranding.Watermark watermark = new InvoiceBranding.Watermark();
    fill(watermark, WATERMARK_KEY, 400, 400);
    stored.setLogo(logo);
    stored.setSignature(signature);
    stored.setWatermark(watermark);
    settings.setBranding(stored);
    when(repository.findByShopId(SHOP)).thenReturn(Optional.of(settings));
    branding = new ShopPrintBrandingImpl(repository, new ShopBrandingService(store, null));
  }

  private static void fill(InvoiceBranding.Part part, String key, int width, int height) {
    part.setAssetKey(key);
    part.setContentType("image/png");
    part.setWidth(width);
    part.setHeight(height);
    part.setEnabled(true);
  }

  @Test
  void a4GivesTheBillsLogoAndSignature() {
    InvoiceBrandingView view = branding.a4(SHOP);

    assertThat(view.logo().widthPx()).isEqualTo(600);
    assertThat(view.logoPosition()).isEqualTo("RIGHT");
    assertThat(view.signature().widthPx()).isEqualTo(500);
  }

  @Test
  void aStoreFailureMeansNoPictures() {
    doThrow(new IllegalStateException("store down")).when(store).get(anyString());

    assertThat(branding.a4(SHOP)).isNull();
  }

  @Test
  void aSettingsReadFailureMeansNoPictures() {
    when(repository.findByShopId(SHOP)).thenThrow(new IllegalStateException("db down"));

    assertThat(branding.a4(SHOP)).isNull();
    assertThat(branding.pictures(SHOP)).isEqualTo(new ShopPrintBranding.Pictures(false, false));
  }

  @Test
  void picturesSaysWhatTheBillPrintsWithoutAskingTheStore() {
    settings.getBranding().getSignature().setEnabled(false);

    assertThat(branding.pictures(SHOP)).isEqualTo(new ShopPrintBranding.Pictures(true, false));
    verifyNoInteractions(store);
  }

  @Test
  void aShopWithoutSavedSettingsHasNoPictures() {
    when(repository.findByShopId(SHOP)).thenReturn(Optional.empty());

    assertThat(branding.a4(SHOP)).isNull();
    assertThat(branding.pictures(SHOP)).isEqualTo(new ShopPrintBranding.Pictures(false, false));
  }
}
