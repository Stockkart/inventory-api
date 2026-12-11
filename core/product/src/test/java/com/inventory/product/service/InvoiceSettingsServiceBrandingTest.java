package com.inventory.product.service;

import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.photo;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.service.DocumentService;
import com.inventory.product.assets.InMemoryShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingImageIntake;
import com.inventory.product.branding.ShopBrandingService;
import com.inventory.product.branding.BrandingTestFixtures;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.PreviewInvoiceSettingsRequest;
import com.inventory.product.rest.dto.request.UpdateInvoiceBrandingRequest;
import com.inventory.product.rest.dto.request.UpdateInvoiceSettingsRequest;
import com.inventory.product.rest.dto.response.InvoiceBrandingResponse;
import com.inventory.product.rest.dto.response.InvoiceSettingsResponse;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Logo, signature and watermark on the invoice settings: upload, replace, remove, read, who may
 * do which, and what the response shows.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InvoiceSettingsServiceBrandingTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";
  private static final String MANAGER = "manager-1";
  private static final String CASHIER = "cashier-1";
  private static final String STRANGER = "stranger-1";
  private static final String KEY_PATTERN =
      "shops/shop-1/invoice/%s-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.%s";

  @Mock private ShopInvoiceSettingsRepository settingsRepository;
  @Mock private ShopRepository shopRepository;
  @Mock private UserShopMembershipService membershipService;
  @Mock private DocumentService documentService;
  @Mock private ShopPermissions shopPermissions;

  private final Map<String, ShopInvoiceSettingsDocument> saved = new LinkedHashMap<>();
  private InMemoryShopAssetStore assetStore;
  private InvoiceSettingsService service;

  @BeforeEach
  void setUp() {
    when(settingsRepository.findByShopId(anyString()))
        .thenAnswer(
            inv ->
                // a fresh object per read, as the database gives
                Optional.ofNullable(saved.get((String) inv.getArgument(0)))
                    .map(InvoiceSettingsService::copyDoc));
    when(settingsRepository.save(any(ShopInvoiceSettingsDocument.class)))
        .thenAnswer(
            inv -> {
              ShopInvoiceSettingsDocument doc = inv.getArgument(0);
              if (doc.getId() == null) {
                doc.setId(UUID.randomUUID().toString());
              }
              saved.put(doc.getShopId(), InvoiceSettingsService.copyDoc(doc));
              return doc;
            });
    for (String member : List.of(OWNER, MANAGER, CASHIER)) {
      when(membershipService.hasAccess(member, SHOP)).thenReturn(true);
    }
    when(membershipService.hasAccess(STRANGER, SHOP)).thenReturn(false);
    when(shopPermissions.hasManagerAccess(SHOP, OWNER)).thenReturn(true);
    when(shopPermissions.hasManagerAccess(SHOP, MANAGER)).thenReturn(true);
    when(shopPermissions.hasManagerAccess(SHOP, CASHIER)).thenReturn(false);
    when(shopPermissions.hasManagerAccess(SHOP, STRANGER)).thenReturn(false);

    assetStore = spy(new InMemoryShopAssetStore());
    service = new InvoiceSettingsService();
    ReflectionTestUtils.setField(service, "settingsRepository", settingsRepository);
    ReflectionTestUtils.setField(service, "shopRepository", shopRepository);
    ReflectionTestUtils.setField(service, "membershipService", membershipService);
    ReflectionTestUtils.setField(service, "shopValidator", new ShopValidator());
    ReflectionTestUtils.setField(service, "documentService", documentService);
    ReflectionTestUtils.setField(service, "shopPermissions", shopPermissions);
    ReflectionTestUtils.setField(service, "assetStore", assetStore);
    ReflectionTestUtils.setField(service, "imageIntake", new BrandingImageIntake());
    ReflectionTestUtils.setField(
        service, "shopBrandingService", new ShopBrandingService(assetStore, null));
  }

  private static MockMultipartFile upload(byte[] bytes) {
    return new MockMultipartFile("file", "picture.png", "image/png", bytes);
  }

  private static MockMultipartFile logoFile() {
    return upload(png(flat(1200, 400, false, 0x2255AA)));
  }

  private InvoiceBranding storedBranding() {
    return saved.get(SHOP).getBranding();
  }

  // ---- upload ----

  @Test
  void aFirstUploadStoresTheImageAndSavesItsDetailsWithTheDefaultChoices() {
    Instant before = Instant.now().minusMillis(1);

    InvoiceSettingsResponse response = service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());

    assertThat(assetStore.objects()).hasSize(1);
    String key = assetStore.objects().keySet().iterator().next();
    assertThat(key).matches(String.format(KEY_PATTERN, "logo", "png"));
    StoredAsset object = assetStore.objects().get(key);
    assertThat(object.contentType()).isEqualTo("image/png");
    assertThat(BrandingTestFixtures.decode(object.bytes()).getWidth()).isEqualTo(600);

    InvoiceBranding.Logo logo = storedBranding().getLogo();
    assertThat(logo.getAssetKey()).isEqualTo(key);
    assertThat(logo.getContentType()).isEqualTo("image/png");
    assertThat(logo.getWidth()).isEqualTo(600);
    assertThat(logo.getHeight()).isEqualTo(200);
    assertThat(logo.getBytes()).isEqualTo(object.bytes().length);
    assertThat(logo.getUpdatedAt()).isBetween(before, Instant.now());
    assertThat(logo.isEnabled()).isTrue();
    assertThat(logo.getPosition()).isEqualTo("LEFT");
    assertThat(logo.getSize()).isEqualTo("MEDIUM");
    assertThat(storedBranding().getSignature()).isNull();
    assertThat(storedBranding().getWatermark()).isNull();
    assertThat(saved.get(SHOP).getUpdatedByUserId()).isEqualTo(OWNER);

    InvoiceBrandingResponse.Logo shown = response.getBranding().getLogo();
    assertThat(response.getBranding().isCanEdit()).isTrue();
    assertThat(shown.isPresent()).isTrue();
    assertThat(shown.isEnabled()).isTrue();
    assertThat(shown.getPosition()).isEqualTo("LEFT");
    assertThat(shown.getSize()).isEqualTo("MEDIUM");
    assertThat(shown.getWidth()).isEqualTo(600);
    assertThat(shown.getHeight()).isEqualTo(200);
    assertThat(shown.getBytes()).isEqualTo(object.bytes().length);
    assertThat(shown.getUpdatedAt()).isEqualTo(logo.getUpdatedAt());
  }

  @Test
  void eachKindGetsItsOwnDefaultsAndKey() {
    service.uploadBrandingImage(SHOP, MANAGER, "signature", upload(png(flat(400, 100, true, 0x000000))));
    InvoiceSettingsResponse response =
        service.uploadBrandingImage(SHOP, MANAGER, "watermark", upload(png(photo(800, 800, 1L))));

    InvoiceBranding.Signature signature = storedBranding().getSignature();
    InvoiceBranding.Watermark watermark = storedBranding().getWatermark();
    assertThat(signature.getAssetKey()).matches(String.format(KEY_PATTERN, "signature", "png"));
    assertThat(signature.getSize()).isEqualTo("MEDIUM");
    assertThat(signature.isEnabled()).isTrue();
    assertThat(watermark.getAssetKey()).matches(String.format(KEY_PATTERN, "watermark", "jpg"));
    assertThat(watermark.getContentType()).isEqualTo("image/jpeg");
    assertThat(watermark.getPlacement()).isEqualTo("CENTER");
    assertThat(watermark.getFade()).isEqualTo("LIGHT");
    assertThat(watermark.isEnabled()).isTrue();
    assertThat(response.getBranding().getSignature().isPresent()).isTrue();
    assertThat(response.getBranding().getWatermark().isPresent()).isTrue();
    assertThat(response.getBranding().getLogo().isPresent()).isFalse();
  }

  @Test
  void aReplacementStoresTheNewImageSavesItThenDeletesTheOldOneAndKeepsTheChoices() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String oldKey = storedBranding().getLogo().getAssetKey();
    service.updateSettings(SHOP, OWNER, brandingRequest(logoChoices(false, "RIGHT", "LARGE")));

    InvoiceSettingsResponse response =
        service.uploadBrandingImage(SHOP, OWNER, "logo", upload(png(flat(300, 300, false, 0x990000))));

    InvoiceBranding.Logo logo = storedBranding().getLogo();
    String newKey = logo.getAssetKey();
    assertThat(newKey).isNotEqualTo(oldKey).matches(String.format(KEY_PATTERN, "logo", "png"));
    assertThat(assetStore.objects()).containsOnlyKeys(newKey);
    assertThat(logo.getWidth()).isEqualTo(300);
    assertThat(logo.isEnabled()).isFalse();
    assertThat(logo.getPosition()).isEqualTo("RIGHT");
    assertThat(logo.getSize()).isEqualTo("LARGE");
    assertThat(response.getBranding().getLogo().getPosition()).isEqualTo("RIGHT");
    assertThat(response.getBranding().getLogo().isEnabled()).isFalse();

    InOrder order = inOrder(assetStore, settingsRepository);
    order.verify(assetStore).put(org.mockito.ArgumentMatchers.eq(newKey), any(), anyString());
    order.verify(settingsRepository).save(any(ShopInvoiceSettingsDocument.class));
    order.verify(assetStore).delete(oldKey);
  }

  @Test
  void anUploadKeepsTheOtherSettingsAndTheOtherImages() {
    UpdateInvoiceSettingsRequest layout = new UpdateInvoiceSettingsRequest();
    layout.setFooterNote("Thank you");
    layout.setDefaultPrinterType("THERMAL_3INCH");
    service.updateSettings(SHOP, CASHIER, layout);
    service.uploadBrandingImage(SHOP, OWNER, "signature", upload(png(flat(400, 100, true, 0))));

    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());

    assertThat(saved.get(SHOP).getFooterNote()).isEqualTo("Thank you");
    assertThat(saved.get(SHOP).getDefaultPrinterType()).isEqualTo("THERMAL_3INCH");
    assertThat(storedBranding().getSignature().getAssetKey()).isNotNull();
    assertThat(storedBranding().getLogo().getAssetKey()).isNotNull();
    assertThat(assetStore.objects()).hasSize(2);
  }

  @Test
  void theKeyAndTypeComeFromTheServerNotFromTheUpload() {
    MockMultipartFile disguised =
        new MockMultipartFile(
            "file", "../../other-shop/evil.svg", "image/svg+xml", png(flat(200, 100, false, 0x00AA00)));

    service.uploadBrandingImage(SHOP, OWNER, "logo", disguised);

    String key = storedBranding().getLogo().getAssetKey();
    assertThat(key).matches(String.format(KEY_PATTERN, "logo", "png")).doesNotContain("evil").doesNotContain("..");
    assertThat(storedBranding().getLogo().getContentType()).isEqualTo("image/png");
    assertThat(assetStore.objects().get(key).contentType()).isEqualTo("image/png");
  }

  @Test
  void aFileThatIsNotAnImageIsRefusedAndNothingIsStored() {
    MockMultipartFile svg =
        new MockMultipartFile(
            "file", "logo.png", "image/png", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes());

    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, "logo", svg))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("PNG or JPEG");
    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, "logo", upload(new byte[0])))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, "logo", null))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(
            () ->
                service.uploadBrandingImage(
                    SHOP, OWNER, "logo", upload(new byte[BrandingImageIntake.MAX_INPUT_BYTES + 1])))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("2 MB");

    assertThat(assetStore.objects()).isEmpty();
    assertThat(saved).isEmpty();
  }

  @Test
  void whenTheStoreFailsNothingIsSavedAndTheMessageIsPlain() {
    doThrow(new IllegalStateException("connection reset")).when(assetStore).put(anyString(), any(), anyString());

    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile()))
        .isInstanceOf(BaseException.class)
        .hasMessage("The image could not be saved. Please try again.")
        .extracting(e -> ((BaseException) e).getErrorCode())
        .isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR);

    verify(settingsRepository, never()).save(any());
  }

  @Test
  void whenTheSettingsCannotBeSavedTheNewObjectIsRemovedAndTheOldOneStays() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String oldKey = storedBranding().getLogo().getAssetKey();
    when(settingsRepository.save(any(ShopInvoiceSettingsDocument.class)))
        .thenThrow(new DataAccessResourceFailureException("database is down"));

    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile()))
        .isInstanceOf(DataAccessResourceFailureException.class);

    assertThat(assetStore.objects()).containsOnlyKeys(oldKey);
    assertThat(storedBranding().getLogo().getAssetKey()).isEqualTo(oldKey);
  }

  @Test
  void aFailedDeleteOfTheOldObjectDoesNotFailTheUpload() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String oldKey = storedBranding().getLogo().getAssetKey();
    doThrow(new IllegalStateException("timeout")).when(assetStore).delete(oldKey);

    InvoiceSettingsResponse response = service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());

    assertThat(response.getBranding().getLogo().isPresent()).isTrue();
    assertThat(storedBranding().getLogo().getAssetKey()).isNotEqualTo(oldKey);
  }

  // ---- delete ----

  @Test
  void deleteRemovesTheDetailsFirstThenTheObject() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    service.uploadBrandingImage(SHOP, OWNER, "signature", upload(png(flat(400, 100, true, 0))));
    String logoKey = storedBranding().getLogo().getAssetKey();
    String signatureKey = storedBranding().getSignature().getAssetKey();
    org.mockito.Mockito.clearInvocations(assetStore, settingsRepository);

    InvoiceSettingsResponse response = service.deleteBrandingImage(SHOP, MANAGER, "logo");

    assertThat(storedBranding().getLogo()).isNull();
    assertThat(storedBranding().getSignature().getAssetKey()).isEqualTo(signatureKey);
    assertThat(assetStore.objects()).containsOnlyKeys(signatureKey);
    assertThat(response.getBranding().getLogo().isPresent()).isFalse();
    assertThat(response.getBranding().getLogo().isEnabled()).isFalse();
    assertThat(response.getBranding().getLogo().getWidth()).isNull();
    assertThat(response.getBranding().getSignature().isPresent()).isTrue();
    InOrder order = inOrder(settingsRepository, assetStore);
    order.verify(settingsRepository).save(any(ShopInvoiceSettingsDocument.class));
    order.verify(assetStore).delete(logoKey);
  }

  @Test
  void deletingTheLastImageLeavesTheShopWithNoBrandingAtAll() {
    service.uploadBrandingImage(SHOP, OWNER, "watermark", upload(png(photo(300, 300, 2L))));

    service.deleteBrandingImage(SHOP, OWNER, "watermark");

    assertThat(storedBranding()).isNull();
    assertThat(assetStore.objects()).isEmpty();
  }

  @Test
  void deletingWhenNothingIsThereChangesNothing() {
    InvoiceSettingsResponse response = service.deleteBrandingImage(SHOP, OWNER, "signature");

    assertThat(response.getBranding().getSignature().isPresent()).isFalse();
    assertThat(response.getShopId()).isEqualTo(SHOP);
    verify(settingsRepository, never()).save(any());
    verify(assetStore, never()).delete(anyString());
  }

  // ---- read ----

  @Test
  void anyMemberMayReadTheImage() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String key = storedBranding().getLogo().getAssetKey();

    StoredAsset image = service.getBrandingImage(SHOP, CASHIER, "logo");

    assertThat(image.contentType()).isEqualTo("image/png");
    assertThat(image.bytes()).isEqualTo(assetStore.objects().get(key).bytes());
  }

  @Test
  void someoneOutsideTheShopMayNotReadOrChangeAnything() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());

    assertThatThrownBy(() -> service.getBrandingImage(SHOP, STRANGER, "logo"))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("access");
    assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, STRANGER, "logo", logoFile()))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.deleteBrandingImage(SHOP, STRANGER, "logo"))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.getSettings(SHOP, STRANGER)).isInstanceOf(ValidationException.class);
    assertThat(assetStore.objects()).hasSize(1);
  }

  @Test
  void readingAnImageThatIsNotThereIsNotFound() {
    assertThatThrownBy(() -> service.getBrandingImage(SHOP, OWNER, "logo"))
        .isInstanceOf(ResourceNotFoundException.class);

    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    assertThatThrownBy(() -> service.getBrandingImage(SHOP, OWNER, "signature"))
        .isInstanceOf(ResourceNotFoundException.class);

    // the details are there but the object is gone
    assetStore.objects().clear();
    assertThatThrownBy(() -> service.getBrandingImage(SHOP, OWNER, "logo"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aStoredKeyOutsideTheShopsFolderIsNeverRead() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    assetStore.put("shops/shop-2/invoice/logo-other.png", new byte[] {1}, "image/png");
    saved.get(SHOP).getBranding().getLogo().setAssetKey("shops/shop-2/invoice/logo-other.png");

    assertThatThrownBy(() -> service.getBrandingImage(SHOP, OWNER, "logo"))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(assetStore, never()).get("shops/shop-2/invoice/logo-other.png");
  }

  @Test
  void anUnknownKindIsNotFound() {
    for (String kind : new String[] {"banner", "LOGO", "", "logo.png", "../logo"}) {
      assertThatThrownBy(() -> service.uploadBrandingImage(SHOP, OWNER, kind, logoFile()))
          .as("upload " + kind)
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(() -> service.deleteBrandingImage(SHOP, OWNER, kind))
          .as("delete " + kind)
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(() -> service.getBrandingImage(SHOP, OWNER, kind))
          .as("read " + kind)
          .isInstanceOf(ResourceNotFoundException.class);
    }
    assertThat(assetStore.objects()).isEmpty();
  }

  // ---- who may edit ----

  @Test
  void aCashierMayNotUploadDeleteOrChangeBrandingChoices() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String key = storedBranding().getLogo().getAssetKey();
    org.mockito.Mockito.clearInvocations(assetStore, settingsRepository);

    assertDenied(() -> service.uploadBrandingImage(SHOP, CASHIER, "logo", logoFile()));
    assertDenied(() -> service.deleteBrandingImage(SHOP, CASHIER, "logo"));
    assertDenied(() -> service.updateSettings(SHOP, CASHIER, brandingRequest(logoChoices(false, null, null))));
    // even an empty branding object counts as asking to edit it
    UpdateInvoiceSettingsRequest empty = new UpdateInvoiceSettingsRequest();
    empty.setBranding(new UpdateInvoiceBrandingRequest());
    assertDenied(() -> service.updateSettings(SHOP, CASHIER, empty));

    verify(settingsRepository, never()).save(any());
    verify(assetStore, never()).put(anyString(), any(), anyString());
    verify(assetStore, never()).delete(anyString());
    assertThat(assetStore.objects()).containsOnlyKeys(key);
    assertThat(storedBranding().getLogo().isEnabled()).isTrue();
  }

  @Test
  void aCashierMayStillChangeTheLayoutAndTheBrandingIsKept() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    InvoiceBranding before = InvoiceBranding.copy(storedBranding());
    UpdateInvoiceSettingsRequest layout = new UpdateInvoiceSettingsRequest();
    layout.setFooterNote("  Goods once sold are not returned  ");

    InvoiceSettingsResponse response = service.updateSettings(SHOP, CASHIER, layout);

    assertThat(response.getFooterNote()).isEqualTo("Goods once sold are not returned");
    assertThat(storedBranding()).isEqualTo(before);
    assertThat(response.getBranding().isCanEdit()).isFalse();
    assertThat(response.getBranding().getLogo().isPresent()).isTrue();
  }

  @Test
  void aManagerMayChangeChoicesAndNullFieldsAreLeftAsTheyAre() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    service.uploadBrandingImage(SHOP, OWNER, "watermark", upload(png(photo(300, 300, 2L))));
    String logoKey = storedBranding().getLogo().getAssetKey();

    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logoChoices(null, "center", null));
    UpdateInvoiceBrandingRequest.Watermark watermark = new UpdateInvoiceBrandingRequest.Watermark();
    watermark.setEnabled(false);
    watermark.setFade(" Strong ");
    branding.setWatermark(watermark);
    UpdateInvoiceSettingsRequest request = new UpdateInvoiceSettingsRequest();
    request.setBranding(branding);

    InvoiceSettingsResponse response = service.updateSettings(SHOP, MANAGER, request);

    InvoiceBranding.Logo logo = storedBranding().getLogo();
    assertThat(logo.getPosition()).isEqualTo("CENTER");
    assertThat(logo.getSize()).isEqualTo("MEDIUM");
    assertThat(logo.isEnabled()).isTrue();
    assertThat(logo.getAssetKey()).isEqualTo(logoKey);
    assertThat(storedBranding().getWatermark().isEnabled()).isFalse();
    assertThat(storedBranding().getWatermark().getFade()).isEqualTo("STRONG");
    assertThat(storedBranding().getWatermark().getPlacement()).isEqualTo("CENTER");
    assertThat(storedBranding().getSignature()).isNull();
    assertThat(response.getBranding().getLogo().getPosition()).isEqualTo("CENTER");
    assertThat(response.getBranding().getWatermark().isEnabled()).isFalse();
    assertThat(response.getBranding().isCanEdit()).isTrue();
  }

  @Test
  void anUnknownChoiceIsRefusedWithAPlainMessageAndNothingChanges() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    InvoiceBranding before = InvoiceBranding.copy(storedBranding());
    org.mockito.Mockito.clearInvocations(settingsRepository);

    assertThatThrownBy(
            () -> service.updateSettings(SHOP, OWNER, brandingRequest(logoChoices(false, "TOP", "LARGE"))))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Logo position must be one of LEFT, CENTER, RIGHT");

    UpdateInvoiceBrandingRequest.Watermark watermark = new UpdateInvoiceBrandingRequest.Watermark();
    watermark.setPlacement("TILED");
    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logoChoices(false, "RIGHT", "LARGE"));
    branding.setWatermark(watermark);
    UpdateInvoiceSettingsRequest request = new UpdateInvoiceSettingsRequest();
    request.setBranding(branding);
    assertThatThrownBy(() -> service.updateSettings(SHOP, OWNER, request))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Watermark placement must be one of CENTER, DIAGONAL");

    UpdateInvoiceBrandingRequest.Signature signature = new UpdateInvoiceBrandingRequest.Signature();
    signature.setSize("");
    UpdateInvoiceBrandingRequest blank = new UpdateInvoiceBrandingRequest();
    blank.setSignature(signature);
    UpdateInvoiceSettingsRequest blankRequest = new UpdateInvoiceSettingsRequest();
    blankRequest.setBranding(blank);
    assertThatThrownBy(() -> service.updateSettings(SHOP, OWNER, blankRequest))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("Signature size");

    verify(settingsRepository, never()).save(any());
    assertThat(storedBranding()).isEqualTo(before);
  }

  @Test
  void choicesSavedBeforeAnImageExistsAreKeptForTheFirstUpload() {
    service.updateSettings(SHOP, OWNER, brandingRequest(logoChoices(null, "RIGHT", "SMALL")));

    InvoiceSettingsResponse beforeUpload = service.getSettings(SHOP, OWNER);
    assertThat(beforeUpload.getBranding().getLogo().isPresent()).isFalse();
    assertThat(beforeUpload.getBranding().getLogo().isEnabled()).isFalse();
    assertThat(beforeUpload.getBranding().getLogo().getPosition()).isEqualTo("RIGHT");

    InvoiceSettingsResponse afterUpload = service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    assertThat(afterUpload.getBranding().getLogo().isPresent()).isTrue();
    assertThat(afterUpload.getBranding().getLogo().isEnabled()).isTrue();
    assertThat(afterUpload.getBranding().getLogo().getPosition()).isEqualTo("RIGHT");
    assertThat(afterUpload.getBranding().getLogo().getSize()).isEqualTo("SMALL");
  }

  // ---- response ----

  @Test
  void brandingIsAlwaysInTheResponseWithDefaultsWhenNothingIsUploaded() {
    InvoiceSettingsResponse forOwner = service.getSettings(SHOP, OWNER);
    InvoiceSettingsResponse forCashier = service.getSettings(SHOP, CASHIER);

    InvoiceBrandingResponse branding = forOwner.getBranding();
    assertThat(branding).isNotNull();
    assertThat(branding.isCanEdit()).isTrue();
    assertThat(forCashier.getBranding().isCanEdit()).isFalse();
    assertThat(branding.getLogo())
        .isEqualTo(new InvoiceBrandingResponse.Logo(false, false, "LEFT", "MEDIUM", null, null, null, null));
    assertThat(branding.getSignature())
        .isEqualTo(new InvoiceBrandingResponse.Signature(false, false, "MEDIUM", null, null, null, null));
    assertThat(branding.getWatermark())
        .isEqualTo(
            new InvoiceBrandingResponse.Watermark(false, false, "CENTER", "LIGHT", null, null, null, null));
    assertThat(forCashier.getBranding().getLogo()).isEqualTo(branding.getLogo());
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void aShopWithSettingsButNoBrandingReadsAsBefore() {
    UpdateInvoiceSettingsRequest layout = new UpdateInvoiceSettingsRequest();
    layout.setFooterNote("Thank you");
    service.updateSettings(SHOP, CASHIER, layout);

    assertThat(saved.get(SHOP).getBranding()).isNull();
    assertThat(service.getOrDefaultForShop(SHOP).getBranding()).isNull();
    assertThat(service.getSettings(SHOP, CASHIER).getBranding().getLogo().isPresent()).isFalse();
  }

  @Test
  void theResponseJsonMatchesTheContractAndNeverCarriesTheAssetKey() throws Exception {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    service.uploadBrandingImage(SHOP, OWNER, "signature", upload(png(flat(400, 100, true, 0))));
    InvoiceSettingsResponse response =
        service.uploadBrandingImage(SHOP, OWNER, "watermark", upload(png(photo(300, 300, 2L))));
    // as Spring Boot configures the application's mapper: dates as ISO-8601 text
    ObjectMapper mapper =
        Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    String json = mapper.writeValueAsString(response);

    assertThat(json).doesNotContain("assetKey").doesNotContain("shops/").doesNotContain("contentType");
    for (String key : assetStore.objects().keySet()) {
      assertThat(json).doesNotContain(key);
    }
    JsonNode branding = mapper.readTree(json).get("branding");
    assertThat(fieldNames(branding)).containsExactlyInAnyOrder("canEdit", "logo", "signature", "watermark");
    assertThat(fieldNames(branding.get("logo")))
        .containsExactlyInAnyOrder(
            "present", "enabled", "position", "size", "width", "height", "bytes", "updatedAt");
    assertThat(fieldNames(branding.get("signature")))
        .containsExactlyInAnyOrder("present", "enabled", "size", "width", "height", "bytes", "updatedAt");
    assertThat(fieldNames(branding.get("watermark")))
        .containsExactlyInAnyOrder(
            "present", "enabled", "placement", "fade", "width", "height", "bytes", "updatedAt");
    assertThat(branding.get("canEdit").isBoolean()).isTrue();
    assertThat(branding.get("logo").get("present").asBoolean()).isTrue();
    assertThat(branding.get("logo").get("width").asInt()).isEqualTo(600);
    assertThat(branding.get("logo").get("updatedAt").asText())
        .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,3})?Z");

    // and when nothing is uploaded: nulls, not missing fields
    saved.clear();
    JsonNode none = mapper.readTree(mapper.writeValueAsString(service.getSettings(SHOP, CASHIER))).get("branding");
    assertThat(none.get("canEdit").asBoolean()).isFalse();
    assertThat(none.get("signature").get("present").asBoolean()).isFalse();
    assertThat(none.get("signature").get("enabled").asBoolean()).isFalse();
    assertThat(none.get("signature").get("size").asText()).isEqualTo("MEDIUM");
    assertThat(none.get("signature").get("width").isNull()).isTrue();
    assertThat(none.get("signature").get("updatedAt").isNull()).isTrue();
  }

  @Test
  void aStoredChoiceThatIsNoLongerAllowedReadsAsTheDefault() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    saved.get(SHOP).getBranding().getLogo().setPosition("TOP");
    saved.get(SHOP).getBranding().getLogo().setSize(null);

    InvoiceBrandingResponse.Logo logo = service.getSettings(SHOP, OWNER).getBranding().getLogo();

    assertThat(logo.getPosition()).isEqualTo("LEFT");
    assertThat(logo.getSize()).isEqualTo("MEDIUM");
    assertThat(service.getOrDefaultForShop(SHOP).getBranding().getLogo().getPosition()).isEqualTo("LEFT");
  }

  // ---- preview and copies ----

  @Test
  void anyMemberMayPreviewBrandingChoicesAndTheyAreCarriedOnTheDraftOnly() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    String key = storedBranding().getLogo().getAssetKey();
    org.mockito.Mockito.clearInvocations(settingsRepository);
    PreviewInvoiceSettingsRequest preview = new PreviewInvoiceSettingsRequest();
    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logoChoices(true, "RIGHT", "SMALL"));
    UpdateInvoiceBrandingRequest.Watermark watermark = new UpdateInvoiceBrandingRequest.Watermark();
    watermark.setPlacement("DIAGONAL");
    branding.setWatermark(watermark);
    preview.setBranding(branding);

    ShopInvoiceSettingsDocument draft = service.draftFromPreview(SHOP, preview);

    assertThat(draft.getBranding().getLogo().getPosition()).isEqualTo("RIGHT");
    assertThat(draft.getBranding().getLogo().getSize()).isEqualTo("SMALL");
    assertThat(draft.getBranding().getLogo().getAssetKey()).isEqualTo(key);
    assertThat(draft.getBranding().getWatermark().getPlacement()).isEqualTo("DIAGONAL");
    assertThat(draft.getBranding().getWatermark().getAssetKey()).isNull();
    assertThat(storedBranding().getLogo().getPosition()).isEqualTo("LEFT");
    assertThat(storedBranding().getWatermark()).isNull();
    verify(settingsRepository, never()).save(any());

    branding.getLogo().setPosition("SIDEWAYS");
    assertThatThrownBy(() -> service.draftFromPreview(SHOP, preview))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("Logo position");
  }

  @Test
  void thePreviewShowsTheStoredImageWithTheUnsavedChoices() {
    when(shopRepository.findById(SHOP)).thenReturn(Optional.of(new com.inventory.product.domain.model.Shop()));
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    PreviewInvoiceSettingsRequest preview = new PreviewInvoiceSettingsRequest();
    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logoChoices(true, "CENTER", "LARGE"));
    preview.setBranding(branding);

    service.previewHtml(SHOP, CASHIER, preview);

    org.mockito.ArgumentCaptor<com.inventory.documentservice.rest.dto.GenerateInvoiceRequest> sent =
        org.mockito.ArgumentCaptor.forClass(com.inventory.documentservice.rest.dto.GenerateInvoiceRequest.class);
    verify(documentService).generateInvoiceHtml(sent.capture());
    com.inventory.documentservice.api.InvoiceBrandingView view = sent.getValue().getBranding();
    assertThat(view.logo().dataUri()).startsWith("data:image/");
    assertThat(view.logoPosition()).isEqualTo("CENTER");
    assertThat(view.logoSize()).isEqualTo("LARGE");
    assertThat(view.signature()).isNull();
    assertThat(view.watermark()).isNull();
    // nothing was saved by previewing
    assertThat(storedBranding().getLogo().getPosition()).isEqualTo("LEFT");
  }

  @Test
  void thePreviewOfASwitchedOffImageAndOfADotMatrixBillShowsNoImage() {
    when(shopRepository.findById(SHOP)).thenReturn(Optional.of(new com.inventory.product.domain.model.Shop()));
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());
    PreviewInvoiceSettingsRequest off = new PreviewInvoiceSettingsRequest();
    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logoChoices(false, null, null));
    off.setBranding(branding);
    PreviewInvoiceSettingsRequest dotMatrix = new PreviewInvoiceSettingsRequest();
    dotMatrix.setPreviewPrinterType("DOT_MATRIX");

    service.previewHtml(SHOP, OWNER, off);
    service.previewHtml(SHOP, OWNER, dotMatrix);

    org.mockito.ArgumentCaptor<com.inventory.documentservice.rest.dto.GenerateInvoiceRequest> sent =
        org.mockito.ArgumentCaptor.forClass(com.inventory.documentservice.rest.dto.GenerateInvoiceRequest.class);
    verify(documentService, org.mockito.Mockito.times(2)).generateInvoiceHtml(sent.capture());
    assertThat(sent.getAllValues().get(0).getBranding()).isNull();
    assertThat(sent.getAllValues().get(1).getBranding()).isNull();
  }

  @Test
  void aPreviewWithoutBrandingKeepsTheSavedBranding() {
    service.uploadBrandingImage(SHOP, OWNER, "logo", logoFile());

    ShopInvoiceSettingsDocument draft = service.draftFromPreview(SHOP, new PreviewInvoiceSettingsRequest());

    assertThat(draft.getBranding()).isEqualTo(storedBranding());
  }

  @Test
  void copyingTheDocumentKeepsEveryFieldIncludingBranding() {
    ShopInvoiceSettingsDocument doc = fullDocument();

    ShopInvoiceSettingsDocument copy = InvoiceSettingsService.copyDoc(doc);

    assertThat(copy).isEqualTo(doc);
    assertThat(copy.getBranding()).isNotSameAs(doc.getBranding());
    assertThat(copy.getBranding().getLogo()).isNotSameAs(doc.getBranding().getLogo());
    // a field added to the document later must be added to copyDoc too
    for (java.lang.reflect.Field field : allFields(ShopInvoiceSettingsDocument.class)) {
      field.setAccessible(true);
      assertThat(ReflectionTestUtils.getField(copy, field.getName()))
          .as("copyDoc keeps " + field.getName())
          .isNotNull();
    }
    for (Object part :
        List.of(copy.getBranding().getLogo(), copy.getBranding().getSignature(), copy.getBranding().getWatermark())) {
      for (java.lang.reflect.Field field : allFields(part.getClass())) {
        assertThat(ReflectionTestUtils.getField(part, field.getName()))
            .as("copy keeps " + part.getClass().getSimpleName() + "." + field.getName())
            .isNotNull();
      }
    }
  }

  // ---- helpers ----

  private void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(BaseException.class)
        .hasMessageContaining("owner, an admin or a manager")
        .extracting(e -> ((BaseException) e).getErrorCode())
        .isEqualTo(ErrorCode.ACCESS_DENIED);
  }

  private static UpdateInvoiceBrandingRequest.Logo logoChoices(Boolean enabled, String position, String size) {
    UpdateInvoiceBrandingRequest.Logo logo = new UpdateInvoiceBrandingRequest.Logo();
    logo.setEnabled(enabled);
    logo.setPosition(position);
    logo.setSize(size);
    return logo;
  }

  private static UpdateInvoiceSettingsRequest brandingRequest(UpdateInvoiceBrandingRequest.Logo logo) {
    UpdateInvoiceBrandingRequest branding = new UpdateInvoiceBrandingRequest();
    branding.setLogo(logo);
    UpdateInvoiceSettingsRequest request = new UpdateInvoiceSettingsRequest();
    request.setBranding(branding);
    return request;
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static List<java.lang.reflect.Field> allFields(Class<?> type) {
    List<java.lang.reflect.Field> fields = new ArrayList<>();
    for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
      for (java.lang.reflect.Field field : c.getDeclaredFields()) {
        if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
          fields.add(field);
        }
      }
    }
    return fields;
  }

  private static ShopInvoiceSettingsDocument fullDocument() {
    ShopInvoiceSettingsDocument doc =
        com.inventory.product.domain.model.InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    doc.setId("settings-1");
    doc.setFooterNote("Thank you");
    doc.setUpdatedAt(Instant.parse("2026-12-10T10:00:00Z"));
    doc.setUpdatedByUserId(OWNER);
    InvoiceBranding branding = new InvoiceBranding();
    InvoiceBranding.Logo logo = new InvoiceBranding.Logo();
    fillPart(logo, "logo", "image/png");
    logo.setPosition("RIGHT");
    logo.setSize("LARGE");
    InvoiceBranding.Signature signature = new InvoiceBranding.Signature();
    fillPart(signature, "signature", "image/png");
    signature.setSize("SMALL");
    InvoiceBranding.Watermark watermark = new InvoiceBranding.Watermark();
    fillPart(watermark, "watermark", "image/jpeg");
    watermark.setPlacement("DIAGONAL");
    watermark.setFade("STRONG");
    branding.setLogo(logo);
    branding.setSignature(signature);
    branding.setWatermark(watermark);
    doc.setBranding(branding);
    return doc;
  }

  private static void fillPart(InvoiceBranding.Part part, String kind, String contentType) {
    part.setAssetKey("shops/" + SHOP + "/invoice/" + kind + "-00000000-0000-0000-0000-000000000000.png");
    part.setContentType(contentType);
    part.setWidth(300);
    part.setHeight(120);
    part.setBytes(4321);
    part.setUpdatedAt(Instant.parse("2026-12-10T10:00:00Z"));
    part.setEnabled(false);
  }
}
