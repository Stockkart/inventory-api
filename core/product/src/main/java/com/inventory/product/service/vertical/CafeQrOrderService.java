package com.inventory.product.service.vertical;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.InsufficientStockException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.cart.CartBuildContext;
import com.inventory.pluginengine.cart.CartLineContributor;
import com.inventory.pluginengine.cart.CartLineInput;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.cart.CartSellMode;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraGroups;
import com.inventory.pluginengine.menu.FoodType;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.plan.api.Entitlements;
import com.inventory.shopvoucher.api.ShopVouchers;
import com.inventory.product.rest.dto.response.CafeQrVoucherResponse;
import com.inventory.product.domain.model.OrderVoucher;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingAssetKeys;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.request.CafeQrQuoteRequest;
import com.inventory.product.rest.dto.response.CafeQrMenuResponse;
import com.inventory.product.rest.dto.response.CafeQrOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrQuoteResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.QuotationService;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The guest side of QR ordering: no login. A guest holds only a table's {@code qrToken} (to see the
 * menu and start a session) and then a {@code groupSecret} (to order again and see their orders).
 * Every price comes from the menu and the lot, never from the request.
 */
@Slf4j
@Service
public class CafeQrOrderService {

  static final int MAX_LINES = 30;
  static final int MAX_QTY = 20;
  static final int MAX_OPEN_PER_GROUP = 3;
  static final int MAX_OPEN_PER_TABLE = 10;
  /** The Shop QR serves the whole shop, not one table (cafe Shop QR). */
  static final int MAX_OPEN_PER_SHOP_QR = 50;
  private static final int MAX_KEY_LENGTH = 100;
  private static final SecureRandom RANDOM = new SecureRandom();

  private final CafeTableRepository tables;
  private final CafeTableGroupRepository groups;
  private final CafeTableOrderRepository orders;
  private final CafeQrSettingsRepository settingsRepository;
  private final ShopRepository shops;
  private final ShopMenuRepository menus;
  private final InventoryRepository inventory;
  private final QuotationService quotations;
  private final CafeStockHoldService holds;
  private final CartContributorResolver contributors;
  private final CartLineSnapshotMapper snapshotMapper;
  private final CheckoutService checkout;
  private final Entitlements entitlements;
  private final CafeQrRateLimiter limiter;
  private final MongoTemplate mongoTemplate;
  private final ShopMenuLookup menuLookup;
  private final ShopAssetStore assetStore;
  private final CafeBestsellers bestsellers;
  private final CafeTableOccupancy occupancy;
  private final CafeTableClaim tableClaim;
  private final CustomerDirectory customers;
  private final CafeTableSessionEnd sessionEnd;
  private final Cache<String, PhotoGate> photoGates =
      Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(60)).maximumSize(10_000).build();

  @Autowired
  private ShopVouchers shopVouchers;

  /** Hands a Shop QR guest a token from the cafe bill sequence; absent only in narrow tests. */
  @Autowired(required = false)
  private QuotationCreateOrchestrator tokens;

  public CafeQrOrderService(
      CafeTableRepository tables,
      CafeTableGroupRepository groups,
      CafeTableOrderRepository orders,
      CafeQrSettingsRepository settingsRepository,
      ShopRepository shops,
      ShopMenuRepository menus,
      InventoryRepository inventory,
      QuotationService quotations,
      CafeStockHoldService holds,
      CartContributorResolver contributors,
      CartLineSnapshotMapper snapshotMapper,
      CheckoutService checkout,
      Entitlements entitlements,
      CafeQrRateLimiter limiter,
      MongoTemplate mongoTemplate,
      ShopMenuLookup menuLookup,
      ShopAssetStore assetStore,
      CafeBestsellers bestsellers,
      CafeTableOccupancy occupancy,
      CafeTableClaim tableClaim,
      CustomerDirectory customers,
      CafeTableSessionEnd sessionEnd) {
    this.tables = tables;
    this.groups = groups;
    this.orders = orders;
    this.settingsRepository = settingsRepository;
    this.shops = shops;
    this.menus = menus;
    this.inventory = inventory;
    this.quotations = quotations;
    this.holds = holds;
    this.contributors = contributors;
    this.snapshotMapper = snapshotMapper;
    this.checkout = checkout;
    this.entitlements = entitlements;
    this.limiter = limiter;
    this.mongoTemplate = mongoTemplate;
    this.menuLookup = menuLookup;
    this.assetStore = assetStore;
    this.bestsellers = bestsellers;
    this.occupancy = occupancy;
    this.tableClaim = tableClaim;
    this.customers = customers;
    this.sessionEnd = sessionEnd;
  }

  // ------------------------------------------------------------------ menu

  public CafeQrMenuResponse menu(String qrToken, String clientIp) {
    CafeTable table = activeTable(qrToken);
    CafeQrSettings settings = requireOrderingOn(table.getShopId());
    limiter.checkMenu(table.getId(), clientIp);
    Shop shop = shops.findById(table.getShopId()).orElseThrow(CafeQrOrderService::unavailable);
    ShopMenuDocument menu =
        menus.findByShopIdAndVerticalId(table.getShopId(), shop.getVerticalId()).orElse(null);

    CafeQrMenuResponse out = new CafeQrMenuResponse();
    out.setShopName(shop.getName());
    // Served like a dish photo, under the table's own token (cafe menu logo).
    if (settings.getLogoPhotoKey() != null) {
      out.setLogoUrl(
          "/api/public/cafe/t/" + qrToken + "/photos/" + BrandingAssetKeys.menuPhotoFile(settings.getLogoPhotoKey()));
    }
    out.setTableName(table.getName());
    out.setPricesIncludeGst(menu == null || !Boolean.FALSE.equals(menu.getMenuPricesIncludeGst()));
    out.setPaymentTiming(settings.getPaymentTiming());
    out.setShopQr(table.isShopQr());
    out.setTableTaken(
        oneCustomer(settings, table) && !occupancy.holding(table.getShopId(), table.getId()).isEmpty());
    if (settings.isShowUpi()) {
      out.setUpiId(settings.getUpiId());
      // An uploaded scanner is served like a dish photo, under the table's own token.
      out.setUpiQrImageUrl(
          settings.getUpiQrPhotoKey() != null
              ? "/api/public/cafe/t/" + qrToken + "/photos/" + BrandingAssetKeys.menuPhotoFile(settings.getUpiQrPhotoKey())
              : settings.getUpiQrImageUrl());
    }
    out.setSections(
        menu == null ? List.of() : sections(table.getShopId(), qrToken, menu, groupsById(menu)));
    if (shopVouchers != null) {
      out.setOffers(shopVouchers.offers(table.getShopId()).stream()
          .map(o -> new CafeQrMenuResponse.Offer(o.code(), o.offerText()))
          .toList());
    }
    out.setExtraGroups(menu == null ? List.of() : usedGroups(out.getSections(), groupsById(menu)));
    return out;
  }

  /**
   * What one configured dish costs, priced by the same contributor and bill arithmetic an order goes
   * through, so the guest's sheet shows the order line's exact figure. Nothing is held or written.
   */
  public CafeQrQuoteResponse quote(String qrToken, CafeQrQuoteRequest request, String clientIp) {
    CafeTable table = activeTable(qrToken);
    requireOrderingOn(table.getShopId());
    limiter.checkQuote(table.getId(), clientIp);
    CafeQrPlaceOrderRequest.Line line = new CafeQrPlaceOrderRequest.Line();
    line.setSellableRef(request.getSellableRef());
    line.setQuantity(request.getQuantity());
    CafeQrPlaceOrderRequest asOrder = new CafeQrPlaceOrderRequest();
    asOrder.setLines(List.of(line));
    PurchaseItem priced = price(table.getShopId(), asOrder).get(0);
    // The contributor rounds each GST head, the bill rounds the line once: 498.76 against 498.75.
    scratchBill(table.getShopId(), List.of(priced));
    CafeQrQuoteResponse out = new CafeQrQuoteResponse();
    out.setName(priced.getName());
    out.setUnitPrice(priced.getPriceToRetail());
    out.setLineTotal(priced.getTotalAmount());
    out.setExtras(
        priced.getExtras() == null
            ? List.of()
            : priced.getExtras().stream()
                .map(
                    e -> {
                      CafeQrQuoteResponse.Extra extra = new CafeQrQuoteResponse.Extra();
                      extra.setName(e.getName());
                      extra.setPrice(e.getPrice());
                      return extra;
                    })
                .toList());
    return out;
  }

  /** What the voucher takes off the dishes picked, before the customer places the order. */
  public CafeQrVoucherResponse voucherPreview(
      String qrToken, CafeQrPlaceOrderRequest request, String clientIp) {
    CafeTable table = activeTable(qrToken);
    requireOrderingOn(table.getShopId());
    limiter.checkQuote(table.getId(), clientIp);
    if (!StringUtils.hasText(request.getVoucherCode())) {
      throw new ValidationException("Enter a voucher code");
    }
    List<PurchaseItem> items = price(table.getShopId(), request);
    OrderVoucher voucher =
        voucherOn(table.getShopId(), request.getVoucherCode(), cleanPhone(request.getPhone()), items);
    CafeTableOrder asOrder = new CafeTableOrder();
    asOrder.setShopId(table.getShopId());
    asOrder.setItems(items);
    return new CafeQrVoucherResponse(voucher.getCode(), voucher.getDiscount(), amountOf(asOrder));
  }

  /** The voucher's terms, split over these lines; refused if it takes nothing off them. */
  private OrderVoucher voucherOn(String shopId, String code, String phone, List<PurchaseItem> items) {
    ShopVouchers.Terms terms = shopVouchers.terms(shopId, code, phone);
    OrderVoucher voucher = new OrderVoucher();
    voucher.setCode(terms.code());
    voucher.setPercent(terms.percent());
    voucher.setValue(terms.value());
    voucher.setMaxDiscount(terms.maxDiscount());
    voucher.setMinimumBill(terms.minimumBill());
    checkout.applyVoucherToLines(shopId, items, voucher);
    if (voucher.getDiscount() != null && voucher.getDiscount().signum() == 0
        && voucher.getMinimumBill() != null) {
      throw new ValidationException(
          "This voucher needs an order of at least ₹" + voucher.getMinimumBill().stripTrailingZeros().toPlainString());
    }
    return voucher;
  }

  /** An order the cashier edited keeps its voucher, worked out again on the new lines. */
  void reapplyVoucher(CafeTableOrder order, List<PurchaseItem> items) {
    if (order.getVoucher() != null) {
      checkout.carryVoucher(order.getShopId(), order.getItems(), items, order.getVoucher());
    }
  }

  /** A rejected order gives its voucher use back. */
  void releaseVoucher(CafeTableOrder order) {
    if (order.getVoucher() != null) {
      shopVouchers.release(order.getId());
    }
  }

  /** A dish photo of the table's shop. The file name is checked before it becomes part of a key. */
  public StoredAsset photo(String qrToken, String file, String clientIp) {
    PhotoGate gate = photoGates.get(qrToken, this::openPhotoGate);
    limiter.checkPhoto(gate.tableId(), clientIp);
    if (file == null || !BrandingAssetKeys.MENU_PHOTO_FILE.matcher(file).matches()) {
      throw new ResourceNotFoundException("No such photo");
    }
    return assetStore
        .get(BrandingAssetKeys.menuFolder(gate.shopId()) + file)
        .orElseThrow(() -> new ResourceNotFoundException("No such photo"));
  }

  /**
   * Table and shop checks for a photo, kept for a minute: a menu page loads many photos at once, and
   * each would otherwise repeat the same reads. A table switched off still serves photos for up to
   * a minute; the photos are public to anyone holding the token anyway.
   */
  private record PhotoGate(String tableId, String shopId) {}

  private PhotoGate openPhotoGate(String qrToken) {
    CafeTable table = activeTable(qrToken);
    requireOrderingOn(table.getShopId());
    return new PhotoGate(table.getId(), table.getShopId());
  }

  private static Map<String, ExtraGroup> groupsById(ShopMenuDocument menu) {
    Map<String, ExtraGroup> byId = new LinkedHashMap<>();
    for (ExtraGroup group : orEmpty(menu.getExtraGroups())) {
      if (group != null && group.getId() != null) {
        byId.putIfAbsent(group.getId(), group);
      }
    }
    return byId;
  }

  /** The groups some listed dish names, once each, in the menu's own order. */
  private static List<CafeQrMenuResponse.ExtraGroup> usedGroups(
      List<CafeQrMenuResponse.Section> sections, Map<String, ExtraGroup> byId) {
    Set<String> used = new HashSet<>();
    for (CafeQrMenuResponse.Section section : sections) {
      for (CafeQrMenuResponse.Item item : section.getItems()) {
        if (item.getExtraGroupIds() != null) {
          used.addAll(item.getExtraGroupIds());
        }
      }
    }
    List<CafeQrMenuResponse.ExtraGroup> out = new ArrayList<>();
    for (ExtraGroup group : byId.values()) {
      if (used.contains(group.getId())) {
        out.add(toGuestGroup(group));
      }
    }
    return out;
  }

  private static CafeQrMenuResponse.ExtraGroup toGuestGroup(ExtraGroup group) {
    CafeQrMenuResponse.ExtraGroup g = new CafeQrMenuResponse.ExtraGroup();
    g.setId(group.getId());
    g.setName(group.getName());
    g.setRequired(group.isRequired());
    g.setMin(group.getMin());
    g.setMax(group.getMax());
    g.setOptions(
        orEmpty(group.getOptions()).stream()
            .map(
                o -> {
                  CafeQrMenuResponse.ExtraOption option = new CafeQrMenuResponse.ExtraOption();
                  option.setId(o.getId());
                  option.setName(o.getName());
                  option.setPrice(o.getPrice() == null ? BigDecimal.ZERO : o.getPrice());
                  option.setFoodType(
                      o.getFoodType() == null || o.getFoodType() == FoodType.NONE
                          ? null
                          : o.getFoodType().name());
                  option.setAvailable(ExtraGroups.isAvailable(o));
                  return option;
                })
            .toList());
    return g;
  }

  private List<CafeQrMenuResponse.Section> sections(
      String shopId, String qrToken, ShopMenuDocument menu, Map<String, ExtraGroup> groupsById) {
    Set<String> top = bestsellers.forShop(shopId);
    List<String> lotIds = new ArrayList<>();
    for (MenuSection section : orEmpty(menu.getSections())) {
      for (MenuItem item : orEmpty(section.getItems())) {
        if (isDirect(item) && StringUtils.hasText(item.getInventoryId())) {
          lotIds.add(item.getInventoryId());
        }
      }
    }
    Map<String, Inventory> lots = new HashMap<>();
    Map<String, Integer> reserved = Map.of();
    if (!lotIds.isEmpty()) {
      inventory.findByIdIn(lotIds).stream()
          .filter(l -> shopId.equals(l.getShopId()))
          .forEach(l -> lots.put(l.getId(), l));
      reserved = quotations.quotedBaseQuantitiesForLots(shopId, null, lotIds);
    }
    List<CafeQrMenuResponse.Section> out = new ArrayList<>();
    List<MenuSection> sorted = new ArrayList<>(orEmpty(menu.getSections()));
    sorted.sort(Comparator.comparing(s -> s.getSortOrder() == null ? 0 : s.getSortOrder()));
    for (MenuSection section : sorted) {
      List<CafeQrMenuResponse.Item> items = new ArrayList<>();
      for (MenuItem item : orEmpty(section.getItems())) {
        if (!Boolean.TRUE.equals(item.getAvailable())) {
          continue;
        }
        CafeQrMenuResponse.Item shown =
            isDirect(item) ? directItem(item, lots, reserved) : menuItem(item);
        if (shown != null && !isDirect(item)) {
          List<String> carried = item.getExtraGroupIds();
          if (carried != null && !carried.isEmpty()) {
            shown.setExtraGroupIds(carried.stream().filter(groupsById::containsKey).toList());
            shown.setSoldOut(ExtraGroups.isSoldOut(item, groupsById));
          }
        }
        if (shown != null) {
          addDetails(shown, item, shopId, qrToken, top);
        }
        if (shown != null) {
          items.add(shown);
        }
      }
      if (!items.isEmpty()) {
        CafeQrMenuResponse.Section s = new CafeQrMenuResponse.Section();
        s.setTitle(section.getTitle());
        s.setItems(items);
        out.add(s);
      }
    }
    return out;
  }

  /** The dish details; only a dish (not a placed stock item) can be a bestseller. */
  private static void addDetails(
      CafeQrMenuResponse.Item shown, MenuItem item, String shopId, String qrToken, Set<String> top) {
    FoodType type = item.getFoodType();
    shown.setFoodType(type == null || type == FoodType.NONE ? null : type.name());
    if (isDirect(item)) {
      return;
    }
    shown.setSpicy(Boolean.TRUE.equals(item.getSpicy()));
    shown.setDescription(item.getDescription());
    if (BrandingAssetKeys.isMenuPhotoOf(item.getPhotoKey(), shopId)) {
      shown.setPhotoUrl(
          "/api/public/cafe/t/" + qrToken + "/photos/" + BrandingAssetKeys.menuPhotoFile(item.getPhotoKey()));
    }
    shown.setBestseller(top.contains(item.getId()));
  }

  private static CafeQrMenuResponse.Item menuItem(MenuItem item) {
    CafeQrMenuResponse.Item shown = new CafeQrMenuResponse.Item();
    shown.setSellableRef("menu:" + item.getId());
    shown.setName(item.getName());
    if (item.getRates() != null && !item.getRates().isEmpty()) {
      shown.setPortions(
          item.getRates().stream()
              .map(r -> {
                CafeQrMenuResponse.Portion p = new CafeQrMenuResponse.Portion();
                p.setId(r.getId());
                p.setName(r.getName());
                p.setPrice(r.getPrice());
                return p;
              })
              .toList());
    } else {
      shown.setPrice(item.getSellingPrice());
    }
    return shown;
  }

  private static CafeQrMenuResponse.Item directItem(
      MenuItem item, Map<String, Inventory> lots, Map<String, Integer> reserved) {
    Inventory lot = lots.get(item.getInventoryId());
    if (lot == null) {
      return null;
    }
    BigDecimal price = lot.getSellingPrice() != null ? lot.getSellingPrice() : lot.getPriceToRetail();
    CafeQrMenuResponse.Item shown = new CafeQrMenuResponse.Item();
    shown.setSellableRef("inventory:" + lot.getId());
    shown.setName(item.getName() != null ? item.getName() : lot.getName());
    shown.setPrice(price);
    shown.setSoldOut(physical(lot) - reserved.getOrDefault(lot.getId(), 0) <= 0);
    return shown;
  }

  // ------------------------------------------------------------------ placing

  /**
   * A phone's first order: opens a session, or joins this guest's own when the shop allows one
   * customer per table, and returns its secret.
   */
  public CafeQrOrderResponse placeFirstOrder(
      String qrToken, String idempotencyKey, CafeQrPlaceOrderRequest request, String clientIp) {
    String key = cleanKey(idempotencyKey);
    CafeTable table = activeTable(qrToken);
    CafeQrSettings settings = requireOrderingOn(table.getShopId());
    limiter.check(table.getId(), clientIp);
    CafeTableOrder existing = orders.findByShopIdAndIdempotencyKey(table.getShopId(), key).orElse(null);
    if (existing != null) {
      return retriedFirstOrder(table, existing);
    }
    String name = cleanName(request.getName());
    String phone = cleanPhone(request.getPhone());
    refuseIfTooMany(table);
    Instant now = Instant.now();
    String newGroupId = ObjectId.get().toHexString();
    boolean oneCustomer = oneCustomer(settings, table);
    Session own = oneCustomer ? takeTable(table, newGroupId, phone, now) : null;
    CafeTableGroup group = null;
    CafeTableOrder saved;
    try {
      List<PurchaseItem> items = price(table.getShopId(), request);
      group =
          own != null
              ? join(own.group(), name, phone)
              : groups.save(withToken(newGroup(table, newGroupId, name, phone, now), table));
      saved = insertOrder(table, group, key, items, request.getOrderType(), request.getVoucherCode(), phone, settings, now, true);
    } catch (RuntimeException e) {
      if (own == null) {
        dropSession(table, newGroupId, group, oneCustomer, now);
      }
      throw e;
    }
    if (!group.getId().equals(saved.getGroupId())) {
      // Two requests with one key raced and the other won: drop the session this one opened.
      if (own == null) {
        dropSession(table, newGroupId, group, oneCustomer, now);
      }
      return retriedFirstOrder(table, saved);
    }
    refuseIfEnded(saved);
    if (own != null) {
      nameOnBill(own.bill(), name, phone);
    }
    CafeQrOrderResponse out = withToken(toResponse(saved), group);
    out.setGroupSecret(group.getGroupSecret());
    return out;
  }

  static CafeTableGroup newGroup(
      CafeTable table, String id, String name, String phone, Instant now) {
    CafeTableGroup group = new CafeTableGroup();
    group.setId(id);
    group.setShopId(table.getShopId());
    group.setTableId(table.getId());
    group.setGroupSecret(newSecret());
    group.setBusinessDate(today().toString());
    group.setCustomerName(name);
    group.setCustomerPhone(phone);
    group.setStatus(CafeTableGroupStatus.OPEN);
    group.setCreatedAt(now);
    return group;
  }

  /** Undoes a session this request opened; {@code group} is null when it was not saved yet. */
  private void dropSession(
      CafeTable table, String newGroupId, CafeTableGroup group, boolean claimed, Instant claimedAt) {
    // Someone may have joined it since; then it is theirs too and stays.
    boolean unjoined = !claimed || tableClaim.releaseUnjoined(table.getId(), newGroupId, claimedAt);
    if (group != null && unjoined) {
      groups.deleteById(group.getId());
    }
  }

  /**
   * A retried first order gets its session secret back, but only for an order that opened or joined
   * its session on this table: a key from someone else's re-order must never hand out their secret.
   */
  private CafeQrOrderResponse retriedFirstOrder(CafeTable table, CafeTableOrder existing) {
    CafeTableGroup group = groups.findById(existing.getGroupId()).orElse(null);
    if (group == null || !existing.isOpensGroup() || !table.getId().equals(existing.getTableId())) {
      throw new BaseException(ErrorCode.DUPLICATE_RESOURCE, "That order key was already used.");
    }
    CafeQrOrderResponse again = withToken(toResponse(existing), group);
    again.setGroupSecret(group.getGroupSecret());
    return again;
  }

  /**
   * For a shop with one customer per table: this guest's session at the table, or null when the
   * table is now claimed for {@code newGroupId}. Anyone else's table is refused.
   */
  private Session takeTable(CafeTable table, String newGroupId, String phone, Instant now) {
    List<Session> holding = occupancy.holding(table.getShopId(), table.getId());
    for (Session session : holding) {
      // A party that paid holds the table until Free table, but takes no more orders.
      if (!CafeTableOccupancy.isPaidHeld(session, now) && isSameGuest(session, phone)) {
        refreshClaim(table, session.group(), now);
        return session;
      }
    }
    if (!holding.isEmpty()) {
      throw tableTaken();
    }
    if (tableClaim.tryClaim(table, newGroupId, now)) {
      return null;
    }
    CafeTableGroup group = tableClaim.awaitSession(table.getId());
    Purchase bill =
        group.getPurchaseId() == null ? null : mongoTemplate.findById(group.getPurchaseId(), Purchase.class);
    if (CafeTableOccupancy.hasEnded(group, bill)) {
      throw CafeTableClaim.beingOpened();
    }
    Session claimed = new Session(group, bill, List.of());
    if (!isSameGuest(claimed, phone)) {
      throw tableTaken();
    }
    if (!tableClaim.renew(table.getId(), group.getId(), Instant.now())) {
      throw CafeTableClaim.beingOpened();
    }
    return claimed;
  }

  /**
   * The session holds the table through its orders, which a Delivered tap can end at any moment; the
   * claim covers the time until this order is saved. Losing it is fine, as the orders still hold.
   */
  private void refreshClaim(CafeTable table, CafeTableGroup group, Instant now) {
    tableClaim.tryClaim(table, group.getId(), now);
  }

  private boolean isSameGuest(Session session, String phone) {
    return phone.equals(bareNumber(session.group().getCustomerPhone()))
        || (session.bill() != null
            && customers
                .findContact(session.bill().getShopId(), session.bill().getCustomerId())
                .filter(c -> phone.equals(bareNumber(c.phone())))
                .isPresent());
  }

  /** Opens it again if it was closed by hand, for today, or the phone would be told it has ended. */
  private CafeTableGroup join(CafeTableGroup group, String name, String phone) {
    // Named fields only: a kitchen press may be setting the bill on this group right now.
    Update update =
        new Update()
            .set("status", CafeTableGroupStatus.OPEN)
            .unset("closedReason")
            .set("businessDate", today().toString());
    if (!StringUtils.hasText(group.getCustomerName())) {
      update.set("customerName", name);
    }
    if (!StringUtils.hasText(group.getCustomerPhone())) {
      update.set("customerPhone", phone);
    }
    CafeTableGroup joined =
        mongoTemplate.findAndModify(
            Query.query(Criteria.where("_id").is(group.getId())),
            update,
            FindAndModifyOptions.options().returnNew(true),
            CafeTableGroup.class);
    if (joined == null) {
      throw CafeTableClaim.beingOpened();
    }
    return joined;
  }

  /**
   * The guest who joined goes on the session's bill, unless it already names a customer. Only a
   * customer the shop already has is linked: a guest's typed details never create or change one.
   */
  private void nameOnBill(Purchase bill, String name, String phone) {
    if (bill == null) {
      return;
    }
    try {
      if (customers.findContact(bill.getShopId(), bill.getCustomerId()).isPresent()) {
        return;
      }
      Update update = new Update().set("updatedAt", Instant.now());
      customers.findByPhone(bill.getShopId(), phone).ifPresent(c -> update.set("customerId", c.id()));
      if (!StringUtils.hasText(bill.getCustomerName())) {
        update.set("customerName", name);
      }
      mongoTemplate.updateFirst(
          Query.query(
              Criteria.where("_id").is(bill.getId())
                  .and("status").in(PurchaseStatus.CREATED, PurchaseStatus.PENDING)
                  .and("customerId").is(bill.getCustomerId())),
          update,
          Purchase.class);
    } catch (RuntimeException e) {
      // The order is already saved and matters more than the name on the bill.
      log.warn("Could not put the joining guest on bill {}", bill.getId(), e);
    }
  }

  /** A later order needs the table to be this session's still, or free to take again. */
  private void keepTable(CafeTable table, CafeTableGroup group) {
    List<Session> holding = occupancy.holding(table.getShopId(), table.getId());
    // Never released if this order fails: another order of the same session may rely on the claim.
    if (holding.isEmpty()) {
      if (!tableClaim.tryClaim(table, group.getId(), Instant.now())) {
        throw tableTaken();
      }
    } else if (holding.stream().anyMatch(s -> group.getId().equals(s.group().getId()))) {
      refreshClaim(table, group, Instant.now());
    } else {
      throw tableTaken();
    }
  }

  private static BaseException tableTaken() {
    return new BaseException(ErrorCode.CAFE_TABLE_TAKEN, ErrorCode.CAFE_TABLE_TAKEN.getMessage());
  }

  /** A later order in an open session. */
  public CafeQrOrderResponse placeOrder(
      String groupSecret, String idempotencyKey, CafeQrPlaceOrderRequest request, String clientIp) {
    String key = cleanKey(idempotencyKey);
    CafeTableGroup group = openGroup(groupSecret);
    CafeQrSettings settings = requireOrderingOn(group.getShopId());
    // A phone that already holds a session secret must not order at a table the shop switched off.
    CafeTable table =
        tables.findByIdAndShopId(group.getTableId(), group.getShopId()).orElseThrow(CafeQrOrderService::unavailable);
    if (!table.isActive()) {
      throw unavailable();
    }
    CafeTableOrder existing = orders.findByShopIdAndIdempotencyKey(group.getShopId(), key).orElse(null);
    if (existing != null) {
      return sameGroupOnly(group, existing);
    }
    limiter.check(table.getId(), clientIp);
    if (openCount("groupId", group.getId()) >= MAX_OPEN_PER_GROUP) {
      throw new ValidationException("You already have " + MAX_OPEN_PER_GROUP + " orders waiting. Wait for one to go through.");
    }
    refuseIfTooMany(table);
    if (oneCustomer(settings, table)) {
      keepTable(table, group);
    }
    List<PurchaseItem> items = price(group.getShopId(), request);
    // The number the voucher preview used; a later order may leave it out.
    String voucherPhone =
        StringUtils.hasText(request.getVoucherCode()) && StringUtils.hasText(request.getPhone())
            ? cleanPhone(request.getPhone())
            : group.getCustomerPhone();
    CafeTableOrder saved = insertOrder(table, group, key, items, request.getOrderType(), request.getVoucherCode(), voucherPhone, settings, Instant.now(), false);
    CafeQrOrderResponse out = withToken(sameGroupOnly(group, saved), group);
    refuseIfEnded(saved);
    return out;
  }

  /** A retry's winner is returned only if it is this session's own order. */
  private CafeQrOrderResponse sameGroupOnly(CafeTableGroup group, CafeTableOrder order) {
    if (!group.getId().equals(order.getGroupId())) {
      throw new BaseException(ErrorCode.DUPLICATE_RESOURCE, "That order key was already used.");
    }
    return toResponse(order);
  }

  public List<CafeQrOrderResponse> listOrders(String groupSecret) {
    CafeTableGroup group = openGroup(groupSecret);
    // What the counter punched is on the bill, not among the orders this phone placed (I3: the
    // earlier version kept a record per counter press).
    return orders.findByGroupIdOrderByCreatedAtAsc(group.getId()).stream()
        .filter(o -> !CafeTableOccupancy.isCounterRecord(o))
        .map(o -> withToken(toResponse(o), group))
        .toList();
  }

  /** A Shop QR guest's token on what the phone reads (cafe Shop QR); null for a table guest. */
  private static CafeQrOrderResponse withToken(CafeQrOrderResponse out, CafeTableGroup group) {
    out.setTokenNo(group.getTokenNo());
    return out;
  }

  /** "I've paid": the cashier still confirms. Only a pay-first order that is waiting for payment. */
  public CafeQrOrderResponse paidClaim(String groupSecret, String orderId) {
    CafeTableGroup group = openGroup(groupSecret);
    // Any time: a guest may also say they paid for an order not yet sent to the kitchen.
    boolean anyTime =
        settingsRepository.findById(group.getShopId())
            .map(CafeQrSettings::getPaymentTiming)
            .orElse(null)
        == CafePaymentTiming.PAY_ANY;
    List<CafeTableOrderStatus> claimable =
        anyTime
            ? List.of(CafeTableOrderStatus.AWAITING_PAYMENT, CafeTableOrderStatus.READY)
            : List.of(CafeTableOrderStatus.AWAITING_PAYMENT);
    CafeTableOrder order =
        orders.findByIdAndGroupId(orderId, group.getId()).orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
    Instant now = Instant.now();
    CafeTableOrder claimed =
        mongoTemplate.findAndModify(
            Query.query(
                Criteria.where("_id").is(order.getId())
                    .and("groupId").is(group.getId())
                    .and("status").in(claimable)),
            new Update()
                .set("status", CafeTableOrderStatus.CUSTOMER_SAYS_PAID)
                .set("paidClaimedAt", now)
                .set("updatedAt", now),
            FindAndModifyOptions.options().returnNew(true),
            CafeTableOrder.class);
    if (claimed == null) {
      // Already claimed or already moved on: report where it stands rather than fail the phone.
      return toResponse(orders.findById(order.getId()).orElse(order));
    }
    try {
      // Re-claim, not extend: the 5-minute hold may have run out and the stock been sold since.
      claimAll(claimed.getShopId(), claimed.getId(), wantedByLot(claimed.getItems()), new ArrayList<>(),
          CafeHoldPolicy.paidClaimedUntil(now));
    } catch (BaseException e) {
      // The guest has said they paid: keep that, flag the order so the cashier can refund it.
      mongoTemplate.updateFirst(
          Query.query(Criteria.where("_id").is(claimed.getId())),
          new Update().set("soldOut", true).set("updatedAt", now),
          CafeTableOrder.class);
      throw e;
    }
    return toResponse(claimed);
  }

  // ------------------------------------------------------------------ internals

  private CafeTableOrder insertOrder(
      CafeTable table,
      CafeTableGroup group,
      String key,
      List<PurchaseItem> items,
      CafeOrderType orderType,
      String voucherCode,
      String voucherPhone,
      CafeQrSettings settings,
      Instant now,
      boolean opensGroup) {
    String shopId = table.getShopId();
    String orderId = ObjectId.get().toHexString();
    Map<String, Integer> wanted = wantedByLot(items);
    List<String> taken = new ArrayList<>();
    OrderVoucher voucher = StringUtils.hasText(voucherCode)
        ? voucherOn(shopId, voucherCode, voucherPhone, items)
        : null;
    try {
      // counted now: a pay-first customer pays the lower amount before anything reaches a bill
      if (voucher != null) {
        shopVouchers.redeem(shopId, voucher.getCode(), orderId, voucherPhone);
      }
      // Only pay first waits for money; pay last and any time hold as pay last does.
      boolean payLast = settings.getPaymentTiming() != CafePaymentTiming.PAY_FIRST;
      claimAll(shopId, orderId, wanted, taken, payLast ? CafeHoldPolicy.payLastUntil(now) : CafeHoldPolicy.unpaidUntil(now));
      CafeTableOrder order = new CafeTableOrder();
      order.setId(orderId);
      order.setShopId(shopId);
      order.setTableId(table.getId());
      order.setTableName(tableNameFor(table, group));
      order.setGroupId(group.getId());
      order.setOrderNo(nextOrderNo(shopId));
      order.setCustomerName(group.getCustomerName());
      order.setCustomerPhone(group.getCustomerPhone());
      order.setIdempotencyKey(key);
      order.setOpensGroup(opensGroup);
      order.setItems(items);
      order.setVoucher(voucher);
      order.setOrderType(CafeOrderType.orDineIn(orderType));
      order.setStatus(
          settings.getPaymentTiming() == CafePaymentTiming.PAY_FIRST
              ? CafeTableOrderStatus.AWAITING_PAYMENT
              : CafeTableOrderStatus.READY);
      order.setCreatedAt(now);
      order.setUpdatedAt(now);
      // Nothing may follow the insert inside this try: once saved, holds belong to the order.
      return orders.insert(order);
    } catch (DuplicateKeyException dup) {
      releaseAll(shopId, orderId, taken);
      if (voucher != null) {
        shopVouchers.release(orderId);
      }
      return orders.findByShopIdAndIdempotencyKey(shopId, key).orElseThrow(() -> dup);
    } catch (RuntimeException e) {
      releaseAll(shopId, orderId, taken);
      if (voucher != null) {
        shopVouchers.release(orderId);
      }
      throw e;
    }
  }

  /** Claims lot by lot in id order; a failure releases what this order already took. */
  void claimAll(
      String shopId, String orderId, Map<String, Integer> wanted, List<String> taken, Instant expiresAt) {
    if (wanted.isEmpty()) {
      return;
    }
    Map<String, Integer> sellReserved =
        quotations.sellReservedBaseQuantitiesForLots(shopId, null, wanted.keySet());
    Map<String, Inventory> lots = new HashMap<>();
    inventory.findByIdIn(new ArrayList<>(wanted.keySet())).forEach(l -> lots.put(l.getId(), l));
    for (Map.Entry<String, Integer> e : wanted.entrySet()) {
      Inventory lot = lots.get(e.getKey());
      int limit = lot == null || !shopId.equals(lot.getShopId()) ? 0 : physical(lot) - sellReserved.getOrDefault(e.getKey(), 0);
      boolean ok = holds.claim(shopId, e.getKey(), orderId, e.getValue(), limit, expiresAt);
      if (!ok) {
        String name = lot != null ? lot.getName() : e.getKey();
        throw new BaseException(ErrorCode.INSUFFICIENT_STOCK, name + ": sold out");
      }
      taken.add(e.getKey());
    }
  }

  private void releaseAll(String shopId, String orderId, List<String> lots) {
    for (String lot : lots) {
      holds.release(shopId, lot, orderId);
    }
  }

  /** Lines priced by the shop's own cart contributor: menu or lot price, GST mode, stock check. */
  List<PurchaseItem> price(String shopId, CafeQrPlaceOrderRequest request) {
    List<CafeQrPlaceOrderRequest.Line> lines = request.getLines();
    if (lines == null || lines.isEmpty()) {
      throw new ValidationException("Add at least one item");
    }
    if (lines.size() > MAX_LINES) {
      throw new ValidationException("At most " + MAX_LINES + " different items per order");
    }
    List<CartLineInput> inputs = new ArrayList<>();
    for (CafeQrPlaceOrderRequest.Line line : lines) {
      requireOnMenu(shopId, line.getSellableRef());
      int qty = line.getQuantity() == null ? 0 : line.getQuantity();
      if (qty < 1 || qty > MAX_QTY) {
        throw new ValidationException("Quantity must be between 1 and " + MAX_QTY);
      }
      inputs.add(
          CartLineInput.builder()
              .sellableRef(line.getSellableRef())
              .quantity(qty)
              .note(cleanNote(line.getNote()))
              .build());
    }
    CartLineContributor contributor =
        contributors.resolveContributor(shopId).orElseThrow(CafeQrOrderService::unavailable);
    contributor.validateRequestItems(inputs);
    CartBuildContext context = contributors.buildContext(shopId);
    List<PurchaseItem> items = new ArrayList<>();
    List<CartLineSnapshot> snapshots;
    try {
      snapshots = contributor.buildLines(inputs, context);
    } catch (InsufficientStockException e) {
      // The exception carries the exact stock count; a guest only learns that it is sold out.
      // The message ends with "(Product ID: .., Available: n, Requested: m)"; keep only the name part.
      throw new BaseException(ErrorCode.INSUFFICIENT_STOCK, e.getMessage().replaceAll("\\s*\\(.*$", ""));
    }
    for (CartLineSnapshot snapshot : snapshots) {
      items.add(snapshotMapper.toPurchaseItem(snapshot));
    }
    return items;
  }

  /**
   * A stock lot can be ordered only if the menu places it and the item is available. Without this a
   * guest could order a lot the shop hid, by its id. Menu refs are checked by the contributor
   * against the menu itself.
   */
  private void requireOnMenu(String shopId, String sellableRef) {
    if (sellableRef != null && sellableRef.startsWith("inventory:")) {
      String lotId = sellableRef.substring("inventory:".length());
      boolean onMenu =
          menuLookup.findDirectLink(shopId, lotId).filter(i -> Boolean.TRUE.equals(i.getAvailable())).isPresent();
      if (!onMenu) {
        throw new ValidationException("That item is not on the menu");
      }
    }
  }

  /**
   * Orders still waiting on someone, counted for the caps. An order stops counting when its hold
   * window ends (unpaid pay-first 5 min, "I've paid" 10 min, untouched pay-last 30 min), so a
   * photo of the QR cannot lock a table with fake orders. An order the cashier has taken a payment
   * on counts until the business day ends.
   *
   * <p>The caps are checked before the order is saved, so they can be exceeded by one when two
   * orders arrive at the same instant; accepted per spec.
   */
  private long openCount(String field, String id) {
    Criteria open = CafeTableOccupancy.stillCounting(Instant.now());
    return mongoTemplate.count(Query.query(Criteria.where(field).is(id).andOperator(open)), CafeTableOrder.class);
  }

  static String cleanNote(String note) {
    if (note == null) {
      return null;
    }
    String clean = note.replaceAll("\\p{Cc}", " ").trim();
    return clean.length() > 120 ? clean.substring(0, 120) : clean;
  }

  static Map<String, Integer> wantedByLot(List<PurchaseItem> items) {
    Map<String, Integer> byLot = new TreeMap<>();
    for (PurchaseItem item : items) {
      String ref = item.getStockRef();
      if (ref != null && ref.startsWith("inventory:")) {
        byLot.merge(ref.substring("inventory:".length()), item.getBaseQuantity() == null ? 0 : item.getBaseQuantity(), Integer::sum);
      }
    }
    return byLot;
  }

  static List<String> heldLots(CafeTableOrder order) {
    return new ArrayList<>(wantedByLot(order.getItems()).keySet());
  }

  CafeQrOrderResponse toResponse(CafeTableOrder order) {
    CafeQrOrderResponse r = new CafeQrOrderResponse();
    r.setId(order.getId());
    r.setOrderNo(order.getOrderNo());
    r.setTableName(order.getTableName());
    r.setStatus(order.getStatus());
    r.setSoldOut(order.isSoldOut());
    r.setCreatedAt(order.getCreatedAt());
    // The bill's arithmetic first: it also sets each line's total, so the phone never multiplies.
    BigDecimal amount = amountOf(order);
    List<CafeQrOrderResponse.Line> lines = new ArrayList<>();
    for (PurchaseItem item : order.getItems()) {
      CafeQrOrderResponse.Line l = new CafeQrOrderResponse.Line();
      l.setName(item.getName());
      l.setQuantity(item.getBaseQuantity() == null ? 0 : item.getBaseQuantity());
      l.setUnitPrice(item.getPriceToRetail());
      l.setLineTotal(item.amountBeforeVoucher());
      l.setNote(item.getNote());
      l.setExtras(toExtras(item.getExtras()));
      lines.add(l);
    }
    r.setLines(lines);
    if (order.getVoucher() != null) {
      r.setVoucherCode(order.getVoucher().getCode());
      r.setVoucherDiscount(order.getVoucher().getDiscount());
    }
    BigDecimal paid = paidOf(order);
    BigDecimal balance = amount.subtract(paid);
    r.setAmount(amount);
    r.setPaid(paid);
    r.setBalance(balance);
    // What the guest pays for this order; nothing once it is rejected.
    r.setDelivered(order.getDeliveredAt() != null);
    r.setPayAmount(order.getStatus() == CafeTableOrderStatus.REJECTED ? BigDecimal.ZERO : balance.max(BigDecimal.ZERO));
    return r;
  }

  private static List<CafeQrOrderResponse.Extra> toExtras(List<PurchaseItem.Extra> extras) {
    if (extras == null || extras.isEmpty()) {
      return null;
    }
    return extras.stream()
        .map(
            e -> {
              CafeQrOrderResponse.Extra extra = new CafeQrOrderResponse.Extra();
              extra.setName(e.getName());
              extra.setPrice(e.getPrice());
              return extra;
            })
        .toList();
  }

  /** The bill's own arithmetic over a throwaway cart: same lines, GST and totals as Sell, before the bill's round-off. */
  private Purchase scratchBill(String shopId, List<PurchaseItem> items) {
    Purchase scratch = new Purchase();
    scratch.setShopId(shopId);
    checkout.applyCartTotals(scratch, new ArrayList<>(items), BillingMode.REGULAR);
    return scratch;
  }

  /**
   * What the order costs, rounded to the rupee (owner decision). The bill rounds once for the whole
   * session, so the difference between the sum of orders and the bill shows up as the balance due
   * at settlement.
   */
  BigDecimal amountOf(CafeTableOrder order) {
    Purchase scratch = scratchBill(order.getShopId(), order.getItems());
    BigDecimal raw =
        nz(scratch.getSubTotal()).add(nz(scratch.getTaxTotal())).subtract(nz(scratch.getSaleAdditionalDiscountTotal()));
    return raw.setScale(0, RoundingMode.HALF_UP).setScale(2);
  }

  private static BigDecimal nz(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }

  static BigDecimal paidOf(CafeTableOrder order) {
    BigDecimal in = order.getPayments().stream().map(CafeTableOrder.Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal out = order.getRefunds().stream().map(CafeTableOrder.Refund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    return in.subtract(out);
  }

  private int nextOrderNo(String shopId) {
    String id = shopId + ":" + today();
    org.bson.Document counter =
        mongoTemplate.findAndModify(
            Query.query(Criteria.where("_id").is(id)),
            new Update().inc("next", 1),
            FindAndModifyOptions.options().returnNew(true).upsert(true),
            org.bson.Document.class,
            "cafe_qr_counters");
    return counter == null ? 1 : counter.getInteger("next", 1);
  }

  /** One customer per table never applies to the Shop QR: it is the whole shop's (cafe Shop QR). */
  static boolean oneCustomer(CafeQrSettings settings, CafeTable table) {
    return !settings.allowsMultipleCustomers() && !table.isShopQr();
  }

  private void refuseIfTooMany(CafeTable table) {
    int cap = table.isShopQr() ? MAX_OPEN_PER_SHOP_QR : MAX_OPEN_PER_TABLE;
    if (openCount("tableId", table.getId()) >= cap) {
      throw new ValidationException(
          table.isShopQr()
              ? "The cafe has too many orders waiting. Ask the staff."
              : "This table has too many orders waiting. Ask the staff.");
    }
  }

  /**
   * A new Shop QR session gets its token before it is saved, so every order and the bill show the
   * same number; a shop without a token sequence falls back to no token.
   */
  private CafeTableGroup withToken(CafeTableGroup group, CafeTable table) {
    if (table.isShopQr() && tokens != null) {
      tokens.allocateTokenForNewQuotation(table.getShopId(), "cafe").ifPresent(group::setTokenNo);
    }
    return group;
  }

  /** What the kitchen and staff read for an order: the table, or a Shop QR guest's token. */
  static String tableNameFor(CafeTable table, CafeTableGroup group) {
    if (table.isShopQr()) {
      return StringUtils.hasText(group.getTokenNo()) ? "Token " + group.getTokenNo() : "No table";
    }
    return table.getName();
  }

  private CafeTable activeTable(String qrToken) {
    if (!StringUtils.hasText(qrToken) || qrToken.length() > 64) {
      throw unavailable();
    }
    CafeTable table = tables.findByQrToken(qrToken).orElseThrow(CafeQrOrderService::unavailable);
    if (!table.isActive()) {
      throw unavailable();
    }
    return table;
  }

  private CafeTableGroup openGroup(String groupSecret) {
    if (!StringUtils.hasText(groupSecret) || groupSecret.length() > 64) {
      throw sessionEnded();
    }
    CafeTableGroup group =
        groups.findByGroupSecret(groupSecret).orElseThrow(CafeQrOrderService::sessionEnded);
    // A session ends with the business day; checked on read, no job.
    if (!today().toString().equals(group.getBusinessDate())
        || CafeTableOccupancy.hasEnded(group, billStatus(group))) {
      throw sessionEnded();
    }
    return group;
  }

  /** The session's shared bill with only its status read: every phone asks this every few seconds. */
  private Purchase billStatus(CafeTableGroup group) {
    if (group.getPurchaseId() == null) {
      return null;
    }
    Query query = Query.query(Criteria.where("_id").is(group.getPurchaseId()));
    query.fields().include("status");
    return mongoTemplate.findOne(query, Purchase.class);
  }

  /**
   * The table's bill may have been settled while this order was being saved. The order then goes to
   * no kitchen: it is rejected, and what it and its session held is given back.
   *
   * <p>A merge ends a session too, but moves its orders first. So the order is read after its session
   * was seen to have ended; one that has moved stands or falls with the session it is in now.
   */
  private void refuseIfEnded(CafeTableOrder order) {
    CafeTableGroup group = groups.findById(order.getGroupId()).orElse(null);
    if (group == null || !CafeTableOccupancy.hasEnded(group, billStatus(group))) {
      return;
    }
    CafeTableOrder current = orders.findById(order.getId()).orElse(order);
    if (!group.getId().equals(current.getGroupId())) {
      refuseIfEnded(current);
      return;
    }
    sessionEnd.rejectUnpaid(current, null);
    tableClaim.release(group.getTableId(), group.getId());
    throw sessionEnded();
  }

  private static BaseException sessionEnded() {
    return new BaseException(ErrorCode.CAFE_GROUP_CLOSED, ErrorCode.CAFE_GROUP_CLOSED.getMessage());
  }

  private CafeQrSettings requireOrderingOn(String shopId) {
    try {
      entitlements.requireFeature(shopId, PlanFeature.CAFE_QR_ORDERING);
    } catch (RuntimeException e) {
      throw unavailable();
    }
    CafeQrSettings settings = settingsRepository.findById(shopId).orElse(null);
    if (settings == null || !settings.isEnabled()) {
      throw unavailable();
    }
    return settings;
  }

  private static BaseException unavailable() {
    return new BaseException(ErrorCode.CAFE_ORDERING_UNAVAILABLE, ErrorCode.CAFE_ORDERING_UNAVAILABLE.getMessage());
  }

  private static String cleanKey(String key) {
    if (!StringUtils.hasText(key) || key.length() > MAX_KEY_LENGTH) {
      throw new ValidationException("Idempotency-Key header is required");
    }
    return key.trim();
  }

  static String cleanName(String raw) {
    String name = raw == null ? "" : raw.replaceAll("\\p{Cc}", " ").trim().replaceAll("\\s+", " ");
    if (name.isEmpty() || name.length() > 60) {
      throw new ValidationException("Enter your name");
    }
    return name;
  }

  /** Ten-digit Indian mobile number; a leading +91 or 0 is dropped. */
  static String cleanPhone(String raw) {
    String digits = bareNumber(raw);
    if (!digits.matches("[6-9]\\d{9}")) {
      throw new ValidationException("Enter a 10-digit mobile number");
    }
    return digits;
  }

  private static String bareNumber(String raw) {
    String digits = raw == null ? "" : raw.replaceAll("\\D", "");
    if (digits.length() == 12 && digits.startsWith("91")) {
      digits = digits.substring(2);
    } else if (digits.length() == 11 && digits.startsWith("0")) {
      digits = digits.substring(1);
    }
    return digits;
  }

  private static String newSecret() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static LocalDate today() {
    return CafeHoldPolicy.today();
  }

  private static boolean isDirect(MenuItem item) {
    return item.getSellMode() == MenuSellMode.direct;
  }

  private static int physical(Inventory lot) {
    return lot.getCurrentBaseCount() != null
        ? lot.getCurrentBaseCount()
        : (lot.getCurrentCount() != null ? lot.getCurrentCount().intValue() : 0);
  }

  private static <T> List<T> orEmpty(List<T> list) {
    return list == null ? List.of() : list;
  }
}
