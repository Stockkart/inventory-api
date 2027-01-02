package com.inventory.product.service.vertical;

import static com.inventory.product.branding.BrandingTestFixtures.jpeg;
import static com.inventory.product.branding.BrandingTestFixtures.photo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingAssetKeys;
import com.inventory.product.branding.BrandingImageIntake;
import com.inventory.product.rest.dto.response.MenuPhotoResponse;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

class MenuPhotoServiceTest {

  private ShopAssetStore store;
  private ShopPermissions permissions;
  private MenuPhotoService service;

  @BeforeEach
  void setUp() {
    store = mock(ShopAssetStore.class);
    permissions = mock(ShopPermissions.class);
    when(permissions.hasAccess(anyString(), anyString())).thenReturn(true);
    when(permissions.hasManagerAccess("shop-1", "owner")).thenReturn(true);
    service =
        new MenuPhotoService(
            new BrandingImageIntake(), store, permissions, mock(ShopValidator.class));
  }

  @Test
  void uploadStoresTheShrunkImageUnderAMenuKey() {
    MockMultipartFile file =
        new MockMultipartFile("file", "p.jpg", "image/jpeg", jpeg(photo(1600, 1200, 1L), 0.8f));

    MenuPhotoResponse out = service.upload("shop-1", "owner", file);

    ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
    verify(store).put(key.capture(), any(byte[].class), eq("image/jpeg"));
    assertThat(BrandingAssetKeys.isMenuPhotoOf(key.getValue(), "shop-1")).isTrue();
    assertThat(out.getPhotoKey()).isEqualTo(key.getValue());
  }

  @Test
  void aLogoUploadIsShrunkToTheLogoBox() throws Exception {
    MockMultipartFile file =
        new MockMultipartFile("file", "logo.jpg", "image/jpeg", jpeg(photo(1600, 1200, 2L), 0.8f));

    service.upload("shop-1", "owner", file, MenuPhotoService.ImageBoxChoice.LOGO.box());

    ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
    verify(store).put(anyString(), bytes.capture(), anyString());
    java.awt.image.BufferedImage stored =
        javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes.getValue()));
    assertThat(Math.max(stored.getWidth(), stored.getHeight())).isLessThanOrEqualTo(512);
    assertThat(bytes.getValue().length).isLessThanOrEqualTo(200 * 1024);
  }

  @Test
  void aCashierCannotUpload() {
    MockMultipartFile file =
        new MockMultipartFile("file", "p.jpg", "image/jpeg", jpeg(photo(400, 300, 1L), 0.8f));

    assertThatThrownBy(() -> service.upload("shop-1", "cashier", file))
        .isInstanceOfSatisfying(
            BaseException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
  }

  @Test
  void getRefusesAKeyOfAnotherShop() {
    assertThatThrownBy(() -> service.get("shop-1", "cashier", "shops/other/menu/dish-x.jpg"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void getReturnsTheStoredBytes() {
    String key = "shops/shop-1/menu/dish-x.jpg";
    when(store.get(key)).thenReturn(Optional.of(new StoredAsset(new byte[] {1, 2}, "image/jpeg")));

    StoredAsset out = service.get("shop-1", "cashier", key);

    assertThat(out.bytes()).containsExactly(1, 2);
    assertThat(out.contentType()).isEqualTo("image/jpeg");
  }
}
