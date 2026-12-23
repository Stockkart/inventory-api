package com.inventory.product.branding;

import com.inventory.product.assets.ShopAssetStore;
import java.util.UUID;
import java.util.regex.Pattern;

/** Builds the object keys of invoice images in a {@link ShopAssetStore}. */
public final class BrandingAssetKeys {

  /** Shop ids are database ids; anything else must never reach a key. */
  private static final Pattern SAFE_SHOP_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

  private BrandingAssetKeys() {}

  /**
   * A new key for an invoice image: {@code shops/{shopId}/invoice/{kind}-{uuid}.{png|jpg}}.
   *
   * @param shopId the signed-in shop (request attribute), never a value from the request body or path
   * @param kind which image
   * @param contentType {@code image/png} or {@code image/jpeg}, as written by the image intake
   */
  public static String newKey(String shopId, BrandingKind kind, String contentType) {
    if (shopId == null || !SAFE_SHOP_ID.matcher(shopId).matches()) {
      throw new IllegalArgumentException("Shop id cannot be used in a storage key");
    }
    if (kind == null) {
      throw new IllegalArgumentException("Image kind is required");
    }
    String extension;
    if (BrandingImageIntake.PNG.equals(contentType)) {
      extension = "png";
    } else if (BrandingImageIntake.JPEG.equals(contentType)) {
      extension = "jpg";
    } else {
      throw new IllegalArgumentException("Only PNG and JPEG images are stored");
    }
    return prefix(shopId) + "invoice/" + kind.key + "-" + UUID.randomUUID() + "." + extension;
  }

  /**
   * A new key for a dish photo: {@code shops/{shopId}/menu/dish-{uuid}.{png|jpg}}. Dish photos are
   * not a {@link BrandingKind}: that would also make them a valid invoice image.
   */
  public static String newMenuPhotoKey(String shopId, String contentType) {
    if (shopId == null || !SAFE_SHOP_ID.matcher(shopId).matches()) {
      throw new IllegalArgumentException("Shop id cannot be used in a storage key");
    }
    String extension;
    if (BrandingImageIntake.PNG.equals(contentType)) {
      extension = "png";
    } else if (BrandingImageIntake.JPEG.equals(contentType)) {
      extension = "jpg";
    } else {
      throw new IllegalArgumentException("Only PNG and JPEG images are stored");
    }
    return menuPrefix(shopId) + "dish-" + UUID.randomUUID() + "." + extension;
  }

  /** What the upload names a dish photo; the public photo route accepts the same shape. */
  public static final Pattern MENU_PHOTO_FILE = Pattern.compile("dish-[A-Za-z0-9-]{1,64}\\.(png|jpg)");

  /** True when the key is a file directly in the shop's own menu folder. */
  public static boolean isMenuPhotoOf(String key, String shopId) {
    if (!belongsToShop(key, shopId) || !key.startsWith(menuPrefix(shopId))) {
      return false;
    }
    String file = key.substring(menuPrefix(shopId).length());
    return MENU_PHOTO_FILE.matcher(file).matches();
  }

  /** The file name of a menu photo key (its last path segment). */
  public static String menuPhotoFile(String key) {
    return key.substring(key.lastIndexOf('/') + 1);
  }

  /** The shop's menu photo folder, with its trailing slash. */
  public static String menuFolder(String shopId) {
    if (shopId == null || !SAFE_SHOP_ID.matcher(shopId).matches()) {
      throw new IllegalArgumentException("Shop id cannot be used in a storage key");
    }
    return menuPrefix(shopId);
  }

  private static String menuPrefix(String shopId) {
    return prefix(shopId) + "menu/";
  }

  /** True when the key lies in the shop's own folder ({@code shops/{shopId}/}). */
  public static boolean belongsToShop(String key, String shopId) {
    return key != null
        && shopId != null
        && SAFE_SHOP_ID.matcher(shopId).matches()
        && key.startsWith(prefix(shopId));
  }

  private static String prefix(String shopId) {
    return "shops/" + shopId + "/";
  }
}
