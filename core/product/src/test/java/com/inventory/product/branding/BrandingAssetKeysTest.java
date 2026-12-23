package com.inventory.product.branding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BrandingAssetKeysTest {

  private static final String UUID_PATTERN =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

  @Test
  void theKeyIsTheShopTheLowerCaseKindARandomIdAndTheExtension() {
    assertThat(BrandingAssetKeys.newKey("65f0a1b2c3d4e5f601234567", BrandingKind.LOGO, "image/png"))
        .matches("shops/65f0a1b2c3d4e5f601234567/invoice/logo-" + UUID_PATTERN + "\\.png");
    assertThat(BrandingAssetKeys.newKey("shop-1", BrandingKind.SIGNATURE, "image/jpeg"))
        .matches("shops/shop-1/invoice/signature-" + UUID_PATTERN + "\\.jpg");
    assertThat(BrandingAssetKeys.newKey("shop-1", BrandingKind.WATERMARK, "image/png"))
        .matches("shops/shop-1/invoice/watermark-" + UUID_PATTERN + "\\.png");
  }

  @Test
  void everyKeyIsNew() {
    assertThat(BrandingAssetKeys.newKey("shop-1", BrandingKind.LOGO, "image/png"))
        .isNotEqualTo(BrandingAssetKeys.newKey("shop-1", BrandingKind.LOGO, "image/png"));
  }

  @Test
  void aShopIdThatCouldLeaveItsFolderIsRefused() {
    for (String shopId : new String[] {"../other-shop", "shop/1", "a b", "", null, "shop.1", "shop%2F1"}) {
      assertThatThrownBy(() -> BrandingAssetKeys.newKey(shopId, BrandingKind.LOGO, "image/png"))
          .as(String.valueOf(shopId))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void onlyPngAndJpegGetAKey() {
    assertThatThrownBy(() -> BrandingAssetKeys.newKey("shop-1", BrandingKind.LOGO, "image/svg+xml"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> BrandingAssetKeys.newKey("shop-1", null, "image/png"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void menuPhotoKeyIsInTheShopsMenuFolder() {
    String key = BrandingAssetKeys.newMenuPhotoKey("shop-1", "image/jpeg");

    assertThat(key).matches("shops/shop-1/menu/dish-" + UUID_PATTERN + "\\.jpg");
    assertThat(BrandingAssetKeys.isMenuPhotoOf(key, "shop-1")).isTrue();
    assertThat(BrandingAssetKeys.menuPhotoFile(key)).startsWith("dish-").endsWith(".jpg");
  }

  @Test
  void isMenuPhotoOfRejectsDotDotAndOtherShopsAndOtherFolders() {
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/shop-1/menu/../invoice/logo-x.png", "shop-1"))
        .isFalse();
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/shop-2/menu/dish-x.jpg", "shop-1")).isFalse();
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/shop-1/invoice/logo-x.png", "shop-1"))
        .isFalse();
    assertThat(BrandingAssetKeys.isMenuPhotoOf(null, "shop-1")).isFalse();
  }

  @Test
  void aMenuPhotoKeyMustLookLikeAnUploadedPhoto() {
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/s1/menu/x.html", "s1")).isFalse();
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/s1/menu/dish-abc-123.jpg", "s1")).isTrue();
    assertThat(BrandingAssetKeys.isMenuPhotoOf("shops/s1/menu/dish-abc-123.png", "s1")).isTrue();
  }
}
