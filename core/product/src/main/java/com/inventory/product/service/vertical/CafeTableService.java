package com.inventory.product.service.vertical;

import com.inventory.product.branding.BrandingAssetKeys;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceExistsException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.util.ClientUrls;
import com.inventory.common.util.ShopSlug;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.rest.dto.request.CafeTableRequest;
import com.inventory.product.rest.dto.response.CafeQrSettingsResponse;
import com.inventory.product.rest.dto.response.CafeTableResponse;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.text.Normalizer;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * A cafe's tables and its QR ordering choices.
 *
 * <p>The QR token is 128 random bits and is the only thing the public side ever sees of a table.
 */
@Service
public class CafeTableService {

  static final int MAX_TABLES_PER_SHOP = 200;
  static final int MAX_NAME_LENGTH = 40;
  private static final Pattern UPI_ID = Pattern.compile("^[A-Za-z0-9._-]{2,64}@[A-Za-z][A-Za-z0-9]{1,63}$");
  /** The web app's theme accents (ui-kit theme/accents.ts). */
  private static final Set<String> COLORS = Set.of("navy", "teal", "indigo", "rose", "amber");
  private static final int MAX_URL_LENGTH = 500;
  private static final SecureRandom RANDOM = new SecureRandom();
  /** The Shop QR's name, and a name key no typed table name can have (names hold no control characters). */
  static final String SHOP_QR_NAME = "Shop QR";
  static final String SHOP_QR_NAME_KEY = "\u0001shop-qr";

  private final CafeTableRepository tables;
  private final CafeTableOccupancy occupancy;
  private final CafeQrSettingsRepository settings;
  private final ShopRepository shops;
  private final MongoTemplate mongoTemplate;
  private final String orderBaseUrl;

  public CafeTableService(
      CafeTableRepository tables,
      CafeTableOccupancy occupancy,
      CafeQrSettingsRepository settings,
      ShopRepository shops,
      MongoTemplate mongoTemplate,
      @Value("${client.url}") String clientUrl,
      @Value("${cafe.guest.url:}") String guestUrl) {
    this.tables = tables;
    this.occupancy = occupancy;
    this.settings = settings;
    this.shops = shops;
    this.mongoTemplate = mongoTemplate;
    // Guests open the QR on their phone and can read the address. A separate guest host
    // (cafe.guest.url, same web app behind it) keeps the shop app's address off the table QR;
    // without it, the first client.url origin is used, as with the upload QR.
    this.orderBaseUrl = ClientUrls.primary(guestUrl == null || guestUrl.isBlank() ? clientUrl : guestUrl);
  }

  public List<CafeTableResponse> list(String shopId) {
    requireShop(shopId);
    String slug = shopSlug(shopId);
    return tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).stream()
        .filter(table -> !table.isShopQr())
        .map(table -> toResponse(table, slug))
        .toList();
  }

  /**
   * The shop's table-less QR (cafe Shop QR), made on first use. Two first uses at once meet on the
   * unique name key, and the loser reads the winner's.
   */
  public CafeTableResponse shopQr(String shopId) {
    requireShop(shopId);
    return toResponse(ensureShopQr(shopId), shopSlug(shopId));
  }

  /** A new Shop QR code; the old printed one stops working at once. */
  public CafeTableResponse regenerateShopQr(String shopId) {
    requireShop(shopId);
    CafeTable table = ensureShopQr(shopId);
    return toResponse(
        modify(shopId, table.getId(), new Update().set("qrToken", newToken()).set("updatedAt", Instant.now()), null),
        shopSlug(shopId));
  }

  private CafeTable ensureShopQr(String shopId) {
    CafeTable found = findShopQr(shopId);
    if (found != null) {
      return found;
    }
    Instant now = Instant.now();
    CafeTable table = new CafeTable();
    table.setShopId(shopId);
    table.setName(SHOP_QR_NAME);
    table.setNameKey(SHOP_QR_NAME_KEY);
    table.setShopQr(true);
    table.setActive(true);
    table.setQrToken(newToken());
    table.setCreatedAt(now);
    table.setUpdatedAt(now);
    try {
      return tables.save(table);
    } catch (DuplicateKeyException e) {
      CafeTable winner = findShopQr(shopId);
      if (winner == null) {
        throw e;
      }
      return winner;
    }
  }

  private CafeTable findShopQr(String shopId) {
    return mongoTemplate.findOne(
        Query.query(Criteria.where("shopId").is(shopId).and("nameKey").is(SHOP_QR_NAME_KEY)), CafeTable.class);
  }

  /**
   * The cap is soft: it is a count before the insert, so concurrent creates at 199 can overshoot
   * it by a few. It stops runaway use, not a precise quota.
   */
  public CafeTableResponse create(String shopId, CafeTableRequest request) {
    requireShop(shopId);
    String name = cleanName(request.getName());
    String key = nameKey(name);
    if (tables.countByShopId(shopId) >= MAX_TABLES_PER_SHOP) {
      throw new ValidationException("A shop can have at most " + MAX_TABLES_PER_SHOP + " tables");
    }
    if (tables.existsByShopIdAndNameKey(shopId, key)) {
      throw new ResourceExistsException("Table", "name", name);
    }
    Instant now = Instant.now();
    CafeTable table = new CafeTable();
    table.setShopId(shopId);
    table.setName(name);
    table.setNameKey(key);
    table.setActive(request.getActive() == null || request.getActive());
    table.setSortOrder(request.getSortOrder() != null ? request.getSortOrder() : 0);
    table.setQrToken(newToken());
    table.setCreatedAt(now);
    table.setUpdatedAt(now);
    return toResponse(save(table, name), shopSlug(shopId));
  }

  public CafeTableResponse update(String shopId, String tableId, CafeTableRequest request) {
    requireShop(shopId);
    CafeTable table = require(shopId, tableId);
    Update update = new Update().set("updatedAt", Instant.now());
    if (table.isShopQr() && (request.getName() != null || request.getSortOrder() != null || request.getColor() != null)) {
      throw new ValidationException("The Shop QR can only be turned on or off");
    }
    if (request.getName() != null) {
      String name = cleanName(request.getName());
      String key = nameKey(name);
      if (!key.equals(table.getNameKey()) && tables.existsByShopIdAndNameKey(shopId, key)) {
        throw new ResourceExistsException("Table", "name", name);
      }
      update.set("name", name).set("nameKey", key);
    }
    if (request.getActive() != null) {
      update.set("active", request.getActive());
    }
    if (request.getSortOrder() != null) {
      update.set("sortOrder", request.getSortOrder());
    }
    if (request.getColor() != null) {
      if (request.getColor().isEmpty()) {
        update.unset("color");
      } else if (COLORS.contains(request.getColor())) {
        update.set("color", request.getColor());
      } else {
        throw new ValidationException("Pick one of the theme colours for the table");
      }
    }
    return toResponse(modify(shopId, tableId, update, request.getName()), shopSlug(shopId));
  }

  /** Issues a new token; the old printed QR stops working at once. */
  public CafeTableResponse regenerateQr(String shopId, String tableId) {
    requireShop(shopId);
    require(shopId, tableId);
    return toResponse(
        modify(shopId, tableId, new Update().set("qrToken", newToken()).set("updatedAt", Instant.now()), null),
        shopSlug(shopId));
  }

  public void delete(String shopId, String tableId) {
    CafeTable table = require(shopId, tableId);
    if (table.isShopQr()) {
      throw new ValidationException("The Shop QR cannot be deleted. Turn it off instead.");
    }
    if (!occupancy.holding(shopId, tableId).isEmpty()) {
      throw new ValidationException(
          "Table " + table.getName() + " has guests ordering. Disable it instead.");
    }
    tables.delete(table);
  }

  public CafeQrSettingsResponse getSettings(String shopId) {
    return settings.findById(shopId).map(CafeTableService::toResponse).orElseGet(CafeQrSettingsResponse::new);
  }

  public CafeQrSettingsResponse saveSettings(
      String shopId, String userId, CafeQrSettingsRequest request) {
    String upiId = trimToNull(request.getUpiId());
    String image = trimToNull(request.getUpiQrImageUrl());
    String photoKey = trimToNull(request.getUpiQrPhotoKey());
    if (photoKey != null && !BrandingAssetKeys.isMenuPhotoOf(photoKey, shopId)) {
      throw new ValidationException("Upload the scanner picture again");
    }
    // Left out (an older screen saving other settings) keeps the logo; empty removes it.
    String logoKey =
        request.getLogoPhotoKey() == null
            ? settings.findById(shopId).map(CafeQrSettings::getLogoPhotoKey).orElse(null)
            : trimToNull(request.getLogoPhotoKey());
    if (logoKey != null && !BrandingAssetKeys.isMenuPhotoOf(logoKey, shopId)) {
      throw new ValidationException("Upload the logo again");
    }
    if (upiId != null && !UPI_ID.matcher(upiId).matches()) {
      throw new ValidationException("UPI id looks wrong, expected something like shop@okaxis");
    }
    if (image != null && !isHttpsUrl(image)) {
      throw new ValidationException("The scanner image must be an https link");
    }
    if (request.isShowUpi() && upiId == null && image == null && photoKey == null) {
      throw new ValidationException("Add a UPI id or a scanner image to show it on the guest's phone");
    }
    CafeQrSettings doc = new CafeQrSettings();
    doc.setId(shopId);
    doc.setEnabled(request.isEnabled());
    doc.setPaymentTiming(
        request.getPaymentTiming() != null ? request.getPaymentTiming() : CafePaymentTiming.PAY_LAST);
    doc.setShowUpi(request.isShowUpi());
    doc.setUpiId(upiId);
    doc.setUpiQrImageUrl(image);
    doc.setUpiQrPhotoKey(photoKey);
    doc.setLogoPhotoKey(logoKey);
    doc.setMultipleCustomersPerTable(
        request.getMultipleCustomersPerTable() != null
            ? request.getMultipleCustomersPerTable()
            : settings.findById(shopId).map(CafeQrSettings::getMultipleCustomersPerTable).orElse(null));
    doc.setUpdatedAt(Instant.now());
    doc.setUpdatedBy(userId);
    return toResponse(settings.save(doc));
  }

  private CafeTable require(String shopId, String tableId) {
    return tables
        .findByIdAndShopId(tableId, shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Table", "id", tableId));
  }

  /**
   * Writes only the fields in {@code update}, so a rename cannot overwrite a token regenerated a
   * moment earlier, and a table deleted meanwhile is not brought back (no upsert).
   */
  private CafeTable modify(String shopId, String tableId, Update update, String nameForError) {
    try {
      CafeTable out =
          mongoTemplate.findAndModify(
              Query.query(Criteria.where("_id").is(tableId).and("shopId").is(shopId)),
              update,
              FindAndModifyOptions.options().returnNew(true),
              CafeTable.class);
      if (out == null) {
        throw new ResourceNotFoundException("Table", "id", tableId);
      }
      return out;
    } catch (DuplicateKeyException e) {
      throw new ResourceExistsException("Table", "name", nameForError);
    }
  }

  static void requireShop(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not selected or user not authenticated");
    }
  }

  private CafeTable save(CafeTable table, String name) {
    try {
      return tables.save(table);
    } catch (DuplicateKeyException e) {
      // Two saves raced past the existence check; the unique index decides.
      throw new ResourceExistsException("Table", "name", name);
    }
  }

  private static String cleanName(String raw) {
    // NFKC folds look-alikes (full-width letters); \p{Zs} also catches non-breaking spaces.
    String name =
        raw == null
            ? ""
            : Normalizer.normalize(raw, Normalizer.Form.NFKC).replaceAll("[\\s\\p{Zs}]+", " ").trim();
    if (name.isEmpty()) {
      throw new ValidationException("Table name is required");
    }
    if (name.length() > MAX_NAME_LENGTH) {
      throw new ValidationException("Table name can be at most " + MAX_NAME_LENGTH + " characters");
    }
    return name;
  }

  private static String nameKey(String name) {
    return name.toLowerCase(Locale.ROOT);
  }

  private static boolean isHttpsUrl(String value) {
    if (value.length() > MAX_URL_LENGTH || value.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
      return false;
    }
    try {
      URI uri = new URI(value);
      return "https".equalsIgnoreCase(uri.getScheme()) && StringUtils.hasText(uri.getHost());
    } catch (URISyntaxException e) {
      return false;
    }
  }

  private static String trimToNull(String value) {
    return StringUtils.hasText(value) ? value.trim() : null;
  }

  private static String newToken() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** The shop's name as it reads in a link; empty when it has no usable letters or the shop is gone. */
  private String shopSlug(String shopId) {
    return shops.findById(shopId).map(Shop::getName).map(ShopSlug::of).orElse("");
  }

  private CafeTableResponse toResponse(CafeTable table, String shopSlug) {
    CafeTableResponse r = new CafeTableResponse();
    r.setId(table.getId());
    r.setName(table.getName());
    r.setActive(table.isActive());
    r.setSortOrder(table.getSortOrder());
    r.setColor(table.getColor());
    r.setShopQr(table.isShopQr());
    r.setQrToken(table.getQrToken());
    // The table is found by its token alone; the shop name in front is only for people reading
    // the link. A name with no letters (or a slug that would shadow the /t/ route) keeps the
    // short form, which stays valid for every QR already printed.
    boolean named = !shopSlug.isEmpty() && !"t".equals(shopSlug);
    r.setOrderUrl(orderBaseUrl + "/" + (named ? shopSlug : "t") + "/" + table.getQrToken());
    r.setCreatedAt(table.getCreatedAt());
    r.setUpdatedAt(table.getUpdatedAt());
    return r;
  }

  private static CafeQrSettingsResponse toResponse(CafeQrSettings doc) {
    CafeQrSettingsResponse r = new CafeQrSettingsResponse();
    r.setEnabled(doc.isEnabled());
    r.setPaymentTiming(doc.getPaymentTiming() != null ? doc.getPaymentTiming() : CafePaymentTiming.PAY_LAST);
    r.setShowUpi(doc.isShowUpi());
    r.setUpiId(doc.getUpiId());
    r.setUpiQrImageUrl(doc.getUpiQrImageUrl());
    r.setUpiQrPhotoKey(doc.getUpiQrPhotoKey());
    r.setLogoPhotoKey(doc.getLogoPhotoKey());
    r.setMultipleCustomersPerTable(doc.allowsMultipleCustomers());
    r.setUpdatedAt(doc.getUpdatedAt());
    return r;
  }
}
