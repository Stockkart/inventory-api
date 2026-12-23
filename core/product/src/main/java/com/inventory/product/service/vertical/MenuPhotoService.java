package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingAssetKeys;
import com.inventory.product.branding.BrandingImage;
import com.inventory.product.branding.BrandingImageIntake;
import com.inventory.product.branding.ImageBox;
import com.inventory.product.rest.dto.response.MenuPhotoResponse;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Dish photos: stored in the shop's own {@code menu/} folder and put on a dish by the next menu
 * save. Not a {@code BrandingKind}: a dish photo must never be a valid invoice image.
 *
 * <p>shortcut: an uploaded photo that is never saved, or later replaced, stays in the store; add a
 * cleanup when storage cost matters.
 */
@Slf4j
@Service
public class MenuPhotoService {

  public static final ImageBox DISH_PHOTO_BOX = new ImageBox(1200, 1200, 200 * 1024);

  private static final String UPLOAD_DENIED = "Only the owner, an admin or a manager can change dish photos";

  private final BrandingImageIntake intake;
  private final ShopAssetStore store;
  private final ShopPermissions permissions;
  private final UserShopMembershipService membership;
  private final ShopValidator shopValidator;

  public MenuPhotoService(
      BrandingImageIntake intake,
      ShopAssetStore store,
      ShopPermissions permissions,
      UserShopMembershipService membership,
      ShopValidator shopValidator) {
    this.intake = intake;
    this.store = store;
    this.permissions = permissions;
    this.membership = membership;
    this.shopValidator = shopValidator;
  }

  /** Owner, admin or manager only. */
  public MenuPhotoResponse upload(String shopId, String userId, MultipartFile file) {
    shopValidator.validateShopAccess(membership.hasAccess(userId, shopId));
    if (!permissions.hasManagerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, UPLOAD_DENIED);
    }
    BrandingImage image = intake.process(readUpload(file), DISH_PHOTO_BOX);
    String key = BrandingAssetKeys.newMenuPhotoKey(shopId, image.contentType());
    try {
      store.put(key, image.bytes(), image.contentType());
    } catch (RuntimeException e) {
      log.error("Could not store a dish photo for shop {}: {}", shopId, e.getMessage(), e);
      throw new BaseException(
          ErrorCode.INTERNAL_SERVER_ERROR, "The image could not be saved. Please try again.");
    }
    return new MenuPhotoResponse(key);
  }

  /** Any member of the shop. */
  public StoredAsset get(String shopId, String userId, String key) {
    shopValidator.validateShopAccess(membership.hasAccess(userId, shopId));
    if (!BrandingAssetKeys.isMenuPhotoOf(key, shopId)) {
      throw new ResourceNotFoundException("No such photo");
    }
    return store.get(key).orElseThrow(() -> new ResourceNotFoundException("No such photo"));
  }

  private static byte[] readUpload(MultipartFile file) {
    if (file == null || file.isEmpty()) {
      throw new ValidationException(BrandingImageIntake.EMPTY_MESSAGE);
    }
    if (file.getSize() > BrandingImageIntake.MAX_INPUT_BYTES) {
      throw new ValidationException(BrandingImageIntake.TOO_LARGE_MESSAGE);
    }
    try {
      return file.getBytes();
    } catch (IOException e) {
      throw new ValidationException("The upload could not be read. Please try again.");
    }
  }
}
