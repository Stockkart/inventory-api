package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceExistsException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.rest.dto.request.CafeTableRequest;
import com.inventory.product.rest.dto.response.CafeQrSettingsResponse;
import com.inventory.product.rest.dto.response.CafeTableResponse;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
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
  private static final int MAX_URL_LENGTH = 500;
  private static final SecureRandom RANDOM = new SecureRandom();

  private final CafeTableRepository tables;
  private final CafeTableGroupRepository groups;
  private final CafeQrSettingsRepository settings;

  public CafeTableService(
      CafeTableRepository tables,
      CafeTableGroupRepository groups,
      CafeQrSettingsRepository settings) {
    this.tables = tables;
    this.groups = groups;
    this.settings = settings;
  }

  public List<CafeTableResponse> list(String shopId) {
    return tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).stream()
        .map(CafeTableService::toResponse)
        .toList();
  }

  public CafeTableResponse create(String shopId, CafeTableRequest request) {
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
    return toResponse(save(table, name));
  }

  public CafeTableResponse update(String shopId, String tableId, CafeTableRequest request) {
    CafeTable table = require(shopId, tableId);
    if (request.getName() != null) {
      String name = cleanName(request.getName());
      String key = nameKey(name);
      if (!key.equals(table.getNameKey()) && tables.existsByShopIdAndNameKey(shopId, key)) {
        throw new ResourceExistsException("Table", "name", name);
      }
      table.setName(name);
      table.setNameKey(key);
    }
    if (request.getActive() != null) {
      table.setActive(request.getActive());
    }
    if (request.getSortOrder() != null) {
      table.setSortOrder(request.getSortOrder());
    }
    table.setUpdatedAt(Instant.now());
    return toResponse(save(table, table.getName()));
  }

  /** Issues a new token; the old printed QR stops working at once. */
  public CafeTableResponse regenerateQr(String shopId, String tableId) {
    CafeTable table = require(shopId, tableId);
    table.setQrToken(newToken());
    table.setUpdatedAt(Instant.now());
    return toResponse(tables.save(table));
  }

  public void delete(String shopId, String tableId) {
    CafeTable table = require(shopId, tableId);
    if (groups.existsByShopIdAndTableIdAndStatus(shopId, tableId, CafeTableGroupStatus.OPEN)) {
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
    if (upiId != null && !UPI_ID.matcher(upiId).matches()) {
      throw new ValidationException("UPI id looks wrong, expected something like shop@okaxis");
    }
    if (image != null && (!image.startsWith("https://") || image.length() > MAX_URL_LENGTH)) {
      throw new ValidationException("The scanner image must be an https link");
    }
    if (request.isShowUpi() && upiId == null && image == null) {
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
    doc.setUpdatedAt(Instant.now());
    doc.setUpdatedBy(userId);
    return toResponse(settings.save(doc));
  }

  private CafeTable require(String shopId, String tableId) {
    return tables
        .findByIdAndShopId(tableId, shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Table", "id", tableId));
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
    String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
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

  private static String trimToNull(String value) {
    return StringUtils.hasText(value) ? value.trim() : null;
  }

  private static String newToken() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static CafeTableResponse toResponse(CafeTable table) {
    CafeTableResponse r = new CafeTableResponse();
    r.setId(table.getId());
    r.setName(table.getName());
    r.setActive(table.isActive());
    r.setSortOrder(table.getSortOrder());
    r.setQrToken(table.getQrToken());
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
    r.setUpdatedAt(doc.getUpdatedAt());
    return r;
  }
}
