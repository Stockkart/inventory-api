package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pricing.api.PricingView;
import com.inventory.pricing.api.PricingLookup;
import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import com.inventory.product.domain.model.enums.BarcodeSource;
import com.inventory.product.domain.repository.BarcodePoolRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.labels.EffectiveLayout;
import com.inventory.product.labels.FieldCatalog;
import com.inventory.product.labels.LabelDataResolver;
import com.inventory.product.labels.LabelDataResolver.LabelTarget;
import com.inventory.product.labels.LabelDataResolver.ResolutionContext;
import com.inventory.product.labels.LabelExtensionReader;
import com.inventory.product.labels.LabelFieldCatalogService;
import com.inventory.product.labels.LabelLayoutService;
import com.inventory.product.labels.LotSelector;
import com.inventory.product.rest.dto.request.AttachBarcodeRequest;
import com.inventory.product.rest.dto.request.BarcodeLabelsRequest;
import com.inventory.product.rest.dto.request.GenerateBarcodesRequest;
import com.inventory.product.rest.dto.response.BarcodeLabelsResponse;
import com.inventory.product.rest.dto.response.BarcodeDeleteRequestResponse;
import com.inventory.product.rest.dto.response.BarcodePoolListResponse;
import com.inventory.product.rest.dto.response.DeleteBarcodesResponse;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse;
import com.inventory.product.rest.dto.response.LabelLayoutResponse;
import com.inventory.product.validation.ProductValidator;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.api.ShopTeam;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

@Slf4j
@Service
@Transactional
public class BarcodeService {

  private static final int MAX_GENERATE = 500;
  private static final int DEFAULT_LIST_LIMIT = 100;
  private static final int MAX_LIST_LIMIT = 500;
  private static final int MAX_LABEL_INPUTS = 500;
  private static final int MAX_DELETE_CODES = 500;
  /** Status filter for UNUSED rows awaiting the owner's delete decision; not a pool status. */
  private static final String DELETE_REQUESTED = "DELETE_REQUESTED";

  /** Where a labels row came from; drives {@link LabelTarget} construction (Req 6.8, 6.9). */
  private record LabelSource(String code, Product product, BarcodePool poolRow) {}

  @Autowired
  private BarcodeGeneratorService barcodeGeneratorService;

  @Autowired
  private BarcodePoolRepository barcodePoolRepository;

  @Autowired
  private ProductRepository productRepository;

  @Autowired
  private InventoryRepository inventoryRepository;

  @Autowired
  private ProductService productService;

  @Autowired
  private ProductValidator productValidator;

  @Autowired
  private MetricsWrapper metrics;

  @Autowired
  private ShopRepository shopRepository;

  @Autowired
  private PricingLookup pricingLookup;

  @Autowired
  private LabelFieldCatalogService catalogService;

  @Autowired
  private LabelLayoutService layoutService;

  @Autowired
  private LabelExtensionReader extensionReader;

  @Autowired
  private LabelDataResolver resolver;

  @Autowired
  private ExistingBarcodeLister existingBarcodeLister;

  @Autowired
  private ShopPermissions shopPermissions;

  @Autowired
  private ShopTeam shopTeam;

  @Autowired
  private MongoTemplate mongoTemplate;

  /**
   * Generate unique codes and store them as UNUSED pool rows (also used for count=1 at registration).
   */
  public GenerateBarcodesResponse generate(GenerateBarcodesRequest request, String shopId) {
    int count = request != null && request.getCount() != null ? request.getCount() : 1;
    if (count < 1 || count > MAX_GENERATE) {
      throw new ValidationException("count must be between 1 and " + MAX_GENERATE);
    }
    String batchId =
        request != null && StringUtils.hasText(request.getBatchId())
            ? request.getBatchId().trim()
            : null;

    Instant now = Instant.now();
    List<GenerateBarcodesResponse.BarcodePoolItemDto> items = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      String code = barcodeGeneratorService.generateUnique(shopId);
      BarcodePool pool = new BarcodePool();
      pool.setShopId(shopId);
      pool.setCode(code);
      pool.setStatus(BarcodePoolStatus.UNUSED);
      pool.setBatchId(batchId);
      pool.setCreatedAt(now);
      pool.setUpdatedAt(now);
      pool = barcodePoolRepository.save(pool);
      items.add(toPoolDto(pool));
    }
    log.info("Generated {} barcodes for shop {}", count, shopId);
    metrics.record(
        ProductMetricsConstants.BARCODES_GENERATED,
        count,
        "module",
        ProductMetricsConstants.MODULE);
    return new GenerateBarcodesResponse(items);
  }

  /**
   * The Barcodes page list. {@code source} GENERATED (default) lists pool rows; EXISTING lists
   * in-stock products' own barcodes ({@link ExistingBarcodeLister}). {@code status} is UNUSED,
   * ATTACHED or DELETE_REQUESTED (UNUSED rows awaiting the owner's delete decision) and also
   * applies while searching.
   */
  @Transactional(readOnly = true)
  public BarcodePoolListResponse list(
      String shopId, String status, String source, String q, Integer limit) {
    int pageSize = limit != null ? Math.min(Math.max(limit, 1), MAX_LIST_LIMIT) : DEFAULT_LIST_LIMIT;
    BarcodeSource from = parseSource(source);
    boolean deleteRequested =
        StringUtils.hasText(status) && DELETE_REQUESTED.equalsIgnoreCase(status.trim());
    BarcodePoolStatus st = deleteRequested ? null : parseStatus(status);
    String query = StringUtils.hasText(q) ? q.trim() : null;
    if (from == BarcodeSource.EXISTING) {
      // Existing rows are product barcodes: always attached, never deletable.
      if (deleteRequested || st == BarcodePoolStatus.UNUSED) {
        return new BarcodePoolListResponse(List.of());
      }
      return new BarcodePoolListResponse(existingBarcodeLister.list(shopId, query, pageSize));
    }
    PageRequest page = PageRequest.of(0, pageSize);
    List<BarcodePool> rows;
    if (deleteRequested && query != null) {
      rows = barcodePoolRepository.searchDeleteRequestedByShopIdAndQuery(shopId, query, page);
    } else if (deleteRequested) {
      rows = barcodePoolRepository.findDeleteRequestedByShopId(shopId, page);
    } else if (query != null && st != null) {
      rows = barcodePoolRepository.searchByShopIdAndStatusAndQuery(shopId, st, query, page);
    } else if (query != null) {
      rows = barcodePoolRepository.searchByShopIdAndQuery(shopId, query, page);
    } else if (st != null) {
      rows = barcodePoolRepository.findByShopIdAndStatus(shopId, st, page);
    } else {
      rows = barcodePoolRepository.findByShopId(shopId, page);
    }
    return new BarcodePoolListResponse(withStockedProducts(rows, shopId));
  }

  private static BarcodeSource parseSource(String source) {
    if (!StringUtils.hasText(source)) {
      return BarcodeSource.GENERATED;
    }
    try {
      return BarcodeSource.valueOf(source.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ValidationException("source must be GENERATED or EXISTING");
    }
  }

  private static BarcodePoolStatus parseStatus(String status) {
    if (!StringUtils.hasText(status)) {
      return null;
    }
    try {
      return BarcodePoolStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ValidationException("status must be UNUSED, ATTACHED or DELETE_REQUESTED");
    }
  }

  /**
   * The owner permanently deletes UNUSED codes; a code attached meanwhile is kept, because the
   * status condition is part of the same delete. Codes may be issued again later.
   */
  public DeleteBarcodesResponse deleteUnused(List<String> codes, String shopId, String userId) {
    requireOwner(shopId, userId, "Only the shop owner can delete barcodes");
    Set<String> normalized = normalizedCodes(codes);
    long deleted =
        barcodePoolRepository.deleteByShopIdAndStatusAndCodeIn(
            shopId, BarcodePoolStatus.UNUSED, normalized);
    log.info("Owner {} deleted {} of {} unused barcodes for shop {}",
        userId, deleted, normalized.size(), shopId);
    return new DeleteBarcodesResponse((int) deleted, normalized.size() - (int) deleted);
  }

  /**
   * Anyone in the shop asks the owner to delete UNUSED codes; nothing is deleted yet. A code
   * already waiting keeps its first asker.
   */
  public BarcodeDeleteRequestResponse requestDelete(
      List<String> codes, String shopId, String userId) {
    Set<String> normalized = normalizedCodes(codes);
    Query unused = new Query(
        Criteria.where("shopId").is(shopId)
            .and("status").is(BarcodePoolStatus.UNUSED)
            .and("code").in(normalized)
            .and("deleteRequestedAt").is(null));
    Instant now = Instant.now();
    String name = askerName(userId);
    Update ask = new Update()
        .set("deleteRequestedByUserId", userId)
        .set("deleteRequestedByName", name)
        .set("deleteRequestedAt", now)
        .set("updatedAt", now);
    long changed = mongoTemplate.updateMulti(unused, ask, BarcodePool.class).getModifiedCount();
    return new BarcodeDeleteRequestResponse((int) changed);
  }

  /** The asker's display name, or null: a failed lookup must not stop the request. */
  private String askerName(String userId) {
    if (!StringUtils.hasText(userId)) {
      return null;
    }
    try {
      return shopTeam.namesOf(List.of(userId)).get(userId);
    } catch (RuntimeException e) {
      log.warn("Could not read the name of user {} for a barcode delete request", userId, e);
      return null;
    }
  }

  /** The owner turns down delete requests; the codes stay UNUSED. */
  public BarcodeDeleteRequestResponse rejectDeleteRequests(
      List<String> codes, String shopId, String userId) {
    requireOwner(shopId, userId, "Only the shop owner can reject delete requests");
    Set<String> normalized = normalizedCodes(codes);
    Query asked = new Query(
        Criteria.where("shopId").is(shopId)
            .and("code").in(normalized)
            .and("deleteRequestedAt").ne(null));
    Update clear = new Update()
        .unset("deleteRequestedByUserId")
        .unset("deleteRequestedByName")
        .unset("deleteRequestedAt")
        .set("updatedAt", Instant.now());
    long changed = mongoTemplate.updateMulti(asked, clear, BarcodePool.class).getModifiedCount();
    return new BarcodeDeleteRequestResponse((int) changed);
  }

  private void requireOwner(String shopId, String userId, String message) {
    if (!StringUtils.hasText(userId) || !shopPermissions.hasOwnerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, message);
    }
  }

  /** Trimmed, distinct, in request order; 1 to {@value #MAX_DELETE_CODES} codes. */
  private Set<String> normalizedCodes(List<String> codes) {
    Set<String> normalized = new LinkedHashSet<>();
    if (codes != null) {
      for (String code : codes) {
        String c = productValidator.normalizeBarcode(code);
        if (c != null) {
          normalized.add(c);
        }
      }
    }
    if (normalized.isEmpty()) {
      throw new ValidationException("codes is required");
    }
    if (normalized.size() > MAX_DELETE_CODES) {
      throw new ValidationException("At most " + MAX_DELETE_CODES + " codes per request");
    }
    return normalized;
  }

  /** An attached code no longer waits for a delete decision. */
  private static void clearDeleteRequest(BarcodePool pool) {
    pool.setDeleteRequestedByUserId(null);
    pool.setDeleteRequestedByName(null);
    pool.setDeleteRequestedAt(null);
  }

  /**
   * Pool rows as listed on the Barcodes page. A row attached to a product with no lot (a rename
   * left it behind) shows the product sharing its code that does have a lot, with that product's
   * name and company, so the page matches what prints ({@link #withLotsWhenShared}). Nothing is
   * written. At most three queries whatever the page size.
   */
  List<GenerateBarcodesResponse.BarcodePoolItemDto> withStockedProducts(
      List<BarcodePool> rows, String shopId) {
    Set<String> stockedIds = productIdsWithLots(
        rows.stream().map(BarcodePool::getProductId).filter(StringUtils::hasText).toList(), shopId);
    Set<String> staleCodes =
        rows.stream()
            .filter(r -> StringUtils.hasText(r.getProductId())
                && !stockedIds.contains(r.getProductId()))
            .map(BarcodePool::getCode)
            .collect(Collectors.toSet());
    Map<String, Product> stockedByCode = stockedProductsByCode(staleCodes, shopId);
    List<GenerateBarcodesResponse.BarcodePoolItemDto> items = new ArrayList<>(rows.size());
    for (BarcodePool pool : rows) {
      boolean stale = StringUtils.hasText(pool.getProductId())
          && !stockedIds.contains(pool.getProductId());
      Product stocked = stale ? stockedByCode.get(pool.getCode()) : null;
      items.add(stocked == null ? toPoolDto(pool) : toPoolDto(pool, stocked));
    }
    return items;
  }

  /** For each code, the newest product carrying it that has a lot; two queries for all codes. */
  private Map<String, Product> stockedProductsByCode(Set<String> codes, String shopId) {
    if (codes.isEmpty()) {
      return Map.of();
    }
    List<Product> products = productRepository.findAllByShopIdAndBarcodeIn(shopId, codes);
    Set<String> withLots =
        productIdsWithLots(products.stream().map(Product::getId).toList(), shopId);
    Comparator<Product> newest = Comparator.comparing(
        Product::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()));
    return products.stream()
        .filter(p -> withLots.contains(p.getId()))
        .collect(Collectors.toMap(Product::getBarcode, p -> p, BinaryOperator.maxBy(newest)));
  }

  /** The ids among {@code productIds} that at least one lot of the shop points at; one query. */
  private Set<String> productIdsWithLots(List<String> productIds, String shopId) {
    if (productIds.isEmpty()) {
      return Set.of();
    }
    return inventoryRepository
        .findProductIdsByShopIdAndProductIdIn(shopId, new HashSet<>(productIds))
        .stream()
        .map(Inventory::getProductId)
        .collect(Collectors.toSet());
  }

  /**
   * Attach an UNUSED pool code (or a free generated code) to a product in place.
   * Does not fork the product.
   */
  public GenerateBarcodesResponse.BarcodePoolItemDto attach(
      String code, AttachBarcodeRequest request, String shopId) {
    if (!StringUtils.hasText(code)) {
      throw new ValidationException("Barcode code is required");
    }
    if (request == null || !StringUtils.hasText(request.getProductId())) {
      throw new ValidationException("productId is required");
    }
    String normalized = productValidator.normalizeBarcode(code);
    productValidator.validateBarcode(normalized);

    Product product = productRepository
        .findByIdAndShopId(request.getProductId().trim(), shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Product", "id", request.getProductId()));

    BarcodePool pool = barcodePoolRepository
        .findByShopIdAndCode(shopId, normalized)
        .orElse(null);

    productService.updateBarcodeInPlace(product.getId(), shopId, normalized);

    Instant now = Instant.now();
    if (pool == null) {
      pool = new BarcodePool();
      pool.setShopId(shopId);
      pool.setCode(normalized);
      pool.setCreatedAt(now);
    }
    pool.setStatus(BarcodePoolStatus.ATTACHED);
    clearDeleteRequest(pool);
    // Codes may be shared; the first attached product stays the pool's label source.
    if (!StringUtils.hasText(pool.getProductId())) {
      pool.setProductId(product.getId());
    }
    fillLabelFromProduct(pool, product);
    pool.setUpdatedAt(now);
    pool = barcodePoolRepository.save(pool);
    return toPoolDto(pool);
  }

  /**
   * Copies the label source product's name and company onto a pool row's sticker text, keeping
   * any text already there (codes may be shared; the first attached product stays the source).
   */
  private static void fillLabelFromProduct(BarcodePool pool, Product product) {
    if (!StringUtils.hasText(pool.getLabelName())) {
      pool.setLabelName(product.getName());
    }
    if (!StringUtils.hasText(pool.getLabelCompany())) {
      pool.setLabelCompany(product.getCompanyName());
    }
  }

  /**
   * When a product is saved with a barcode that exists in the pool, mark it ATTACHED and fill the
   * pool row's label (name, company) from the label source product, as the Attach button does.
   * Codes may be shared by several products; the first attached product stays the label source.
   * Saving that product again also fills a label left blank by older versions.
   */
  public void claimPoolForProduct(String shopId, String productId, String barcode) {
    String normalized = productValidator.normalizeBarcode(barcode);
    if (normalized == null || !StringUtils.hasText(productId)) {
      return;
    }
    Optional<BarcodePool> existing = barcodePoolRepository.findByShopIdAndCode(shopId, normalized);
    if (existing.isEmpty()) {
      return;
    }
    BarcodePool pool = existing.get();
    boolean alreadyAttached =
        pool.getStatus() == BarcodePoolStatus.ATTACHED && StringUtils.hasText(pool.getProductId());
    boolean labelComplete =
        StringUtils.hasText(pool.getLabelName()) && StringUtils.hasText(pool.getLabelCompany());
    if (alreadyAttached && labelComplete) {
      return;
    }
    if (!alreadyAttached) {
      pool.setStatus(BarcodePoolStatus.ATTACHED);
      pool.setProductId(productId);
      clearDeleteRequest(pool);
    }
    // Same sticker text as the Attach button: from the label source product (the first one
    // attached), so codes claimed on Product Entry show a Label too.
    productRepository
        .findByIdAndShopId(pool.getProductId(), shopId)
        .ifPresent(product -> fillLabelFromProduct(pool, product));
    pool.setUpdatedAt(Instant.now());
    barcodePoolRepository.save(pool);
  }

  /**
   * Hands the pool rows of a product that is about to be deleted to its replacement. A row whose
   * code the replacement carries is attached to it and takes its sticker text; any other row goes
   * back to {@code UNUSED}, since no product holds that code any more.
   */
  public void movePoolToProduct(String shopId, String fromProductId, Product to) {
    if (!StringUtils.hasText(fromProductId)) {
      return;
    }
    List<BarcodePool> rows = barcodePoolRepository.findAllByShopIdAndProductId(shopId, fromProductId);
    String toCode = to == null ? null : productValidator.normalizeBarcode(to.getBarcode());
    Instant now = Instant.now();
    for (BarcodePool pool : rows) {
      if (toCode != null && toCode.equals(pool.getCode())) {
        pool.setProductId(to.getId());
        pool.setLabelName(to.getName());
        pool.setLabelCompany(to.getCompanyName());
      } else {
        pool.setStatus(BarcodePoolStatus.UNUSED);
        pool.setProductId(null);
      }
      pool.setUpdatedAt(now);
      barcodePoolRepository.save(pool);
    }
  }

  @Transactional(readOnly = true)
  public BarcodeLabelsResponse labels(BarcodeLabelsRequest request, String shopId) {
    if (request == null) {
      throw new ValidationException("Request is required");
    }
    int inputCount =
        (request.getProductIds() == null ? 0 : request.getProductIds().size())
            + (request.getCodes() == null ? 0 : request.getCodes().size());
    if (inputCount > MAX_LABEL_INPUTS) {
      throw new ValidationException(
          "At most " + MAX_LABEL_INPUTS + " productIds and codes per request");
    }
    // Keyed by code + product: a shared code prints one label per product.
    Map<String, BarcodeLabelsResponse.BarcodeLabelDto> byCode = new LinkedHashMap<>();
    // Same keys as byCode; remembers the product / pool row each DTO was built from.
    Map<String, LabelSource> sources = new HashMap<>();
    Set<String> codesWithProduct = new HashSet<>();

    // Every lookup below is one query for the whole request, never one per code or product.
    List<String> productIds = request.getProductIds() == null ? List.of()
        : request.getProductIds().stream().filter(StringUtils::hasText).map(String::trim)
            .distinct().toList();
    if (!productIds.isEmpty()) {
      Map<String, Product> byId = productRepository.findAllByShopIdAndIdIn(shopId, productIds)
          .stream().collect(Collectors.toMap(Product::getId, p -> p, (x, y) -> x));
      for (String productId : productIds) {
        Product product = byId.get(productId);
        if (product == null || !StringUtils.hasText(product.getBarcode())) {
          continue;
        }
        putProductLabel(byCode, sources, product.getBarcode(), product);
        codesWithProduct.add(product.getBarcode());
      }
    }

    Set<String> codes = new LinkedHashSet<>();
    if (request.getCodes() != null) {
      for (String code : request.getCodes()) {
        String normalized = productValidator.normalizeBarcode(code);
        if (normalized != null && !codesWithProduct.contains(normalized)) {
          codes.add(normalized);
        }
      }
    }
    if (!codes.isEmpty()) {
      Map<String, List<Product>> productsByCode = productRepository
          .findAllByShopIdAndBarcodeIn(shopId, codes).stream()
          .collect(Collectors.groupingBy(Product::getBarcode, LinkedHashMap::new, Collectors.toList()));
      Set<String> withLots = productIdsWithLots(
          productsByCode.values().stream().filter(ps -> ps.size() > 1)
              .flatMap(List::stream).map(Product::getId).toList(),
          shopId);
      List<String> codesWithoutProduct =
          codes.stream().filter(c -> !productsByCode.containsKey(c)).toList();
      Map<String, BarcodePool> poolByCode = codesWithoutProduct.isEmpty() ? Map.of()
          : barcodePoolRepository.findByShopIdAndCodeIn(shopId, codesWithoutProduct).stream()
              .collect(Collectors.toMap(BarcodePool::getCode, p -> p, (x, y) -> x));
      for (String normalized : codes) {
        List<Product> products = productsByCode.get(normalized);
        if (products != null) {
          for (Product product : withLotsWhenShared(products, withLots)) {
            putProductLabel(byCode, sources, normalized, product);
          }
          continue;
        }
        BarcodePool pool = poolByCode.get(normalized);
        if (pool != null) {
          byCode.put(
              normalized,
              new BarcodeLabelsResponse.BarcodeLabelDto(
                  normalized,
                  pool.getLabelName(),
                  pool.getLabelCompany(),
                  pool.getLabelPrice(),
                  pool.getProductId()));
          sources.put(normalized, new LabelSource(normalized, null, pool));
        } else {
          byCode.put(
              normalized,
              new BarcodeLabelsResponse.BarcodeLabelDto(normalized, null, null, null, null));
          sources.put(normalized, new LabelSource(normalized, null, null));
        }
      }
    }

    LabelLayoutResponse layout = resolveLabelValues(byCode, sources, request.getInventoryIds(), shopId);
    return new BarcodeLabelsResponse(new ArrayList<>(byCode.values()), layout);
  }

  /**
   * A code shared by several products prints one sticker per product. Keeps only the products the
   * shop has a lot for (sold-out lots included), so a product a rename left behind with no stock
   * prints nothing. When none has a lot (code printed before stock-in) every product is kept.
   */
  List<Product> withLotsWhenShared(List<Product> products, String shopId) {
    if (products.size() < 2) {
      return products;
    }
    return withLotsWhenShared(
        products, productIdsWithLots(products.stream().map(Product::getId).toList(), shopId));
  }

  /** As {@link #withLotsWhenShared(List, String)}, with the products that have a lot known. */
  private static List<Product> withLotsWhenShared(List<Product> products, Set<String> withLots) {
    if (products.size() < 2) {
      return products;
    }
    List<Product> stocked = products.stream().filter(p -> withLots.contains(p.getId())).toList();
    return stocked.isEmpty() ? products : stocked;
  }

  /**
   * Fills {@code values} on every DTO against the shop's effective layout (Req 6.1, 6.11, 6.12)
   * and returns that layout. All documents are batch-loaded once per request; the lot per product
   * is {@link LotSelector}'s pick unless the request pins one via {@code inventoryIds} (Req 6.5),
   * which is validated before any value is produced (Req 6.14).
   */
  private LabelLayoutResponse resolveLabelValues(
      Map<String, BarcodeLabelsResponse.BarcodeLabelDto> byCode,
      Map<String, LabelSource> sources,
      Map<String, String> requestedInventoryIds,
      String shopId) {
    Shop shop =
        shopRepository
            .findById(shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Shop", "shopId", shopId));
    FieldCatalog catalog = catalogService.catalog(shop);
    LabelLayoutResponse layout = layoutService.responseFor(shopId, catalog);
    EffectiveLayout effective = layout.toEffectiveLayout();
    ResolutionContext ctx = new ResolutionContext(shop, catalog, effective);

    // Lots for every product that made it into the response, in one query.
    Set<String> productIds = new LinkedHashSet<>();
    for (LabelSource source : sources.values()) {
      if (source.product() != null) {
        productIds.add(source.product().getId());
      }
    }
    List<Inventory> lots =
        productIds.isEmpty()
            ? List.of()
            : inventoryRepository.findByShopIdAndProductIdIn(shopId, productIds);
    Map<String, Inventory> autoLot = LotSelector.selectPerProduct(lots);
    fillPricesFromNewestLots(byCode, sources, lots);
    Map<String, Inventory> lotById = new HashMap<>();
    for (Inventory lot : lots) {
      if (lot != null && lot.getId() != null) {
        lotById.put(lot.getId(), lot);
      }
    }

    // Explicit lots (code → inventoryId); fail fast on anything that does not line up.
    Map<String, Inventory> explicitLot = new HashMap<>();
    if (requestedInventoryIds != null) {
      for (Map.Entry<String, String> entry : requestedInventoryIds.entrySet()) {
        String code = productValidator.normalizeBarcode(entry.getKey());
        String inventoryId = entry.getValue();
        if (code == null || !StringUtils.hasText(inventoryId)) {
          continue;
        }
        Inventory lot = lotById.get(inventoryId.trim());
        if (lot == null) {
          lot =
              inventoryRepository
                  .findById(inventoryId.trim())
                  .filter(l -> shopId.equals(l.getShopId()))
                  .orElse(null);
        }
        if (lot == null || !codeHasProduct(sources, code, lot.getProductId())) {
          throw new ValidationException(
              "inventoryId "
                  + inventoryId
                  + " does not exist or does not belong to the product for code "
                  + code);
        }
        explicitLot.put(code, lot);
      }
    }

    // Chosen lot per response row, then pricing docs and extension rows for those lots.
    Map<String, Inventory> chosenLot = new HashMap<>();
    Set<String> pricingIds = new LinkedHashSet<>();
    Set<String> lotIds = new LinkedHashSet<>();
    for (Map.Entry<String, LabelSource> entry : sources.entrySet()) {
      LabelSource source = entry.getValue();
      if (source.product() == null) {
        continue;
      }
      Inventory explicit = explicitLot.get(source.code());
      Inventory lot =
          explicit != null && source.product().getId().equals(explicit.getProductId())
              ? explicit
              : autoLot.get(source.product().getId());
      if (lot == null) {
        continue;
      }
      chosenLot.put(entry.getKey(), lot);
      if (StringUtils.hasText(lot.getPricingId())) {
        pricingIds.add(lot.getPricingId());
      }
      if (StringUtils.hasText(lot.getId())) {
        lotIds.add(lot.getId());
      }
    }
    Map<String, PricingView> pricingById = new HashMap<>();
    if (!pricingIds.isEmpty()) {
      for (PricingView pricing : pricingLookup.findAllById(pricingIds)) {
        if (pricing != null && pricing.id() != null) {
          pricingById.put(pricing.id(), pricing);
        }
      }
    }
    Map<String, Map<String, Object>> extRows = extensionReader.readByInventoryIds(shop, lotIds);

    for (Map.Entry<String, BarcodeLabelsResponse.BarcodeLabelDto> entry : byCode.entrySet()) {
      LabelSource source = sources.get(entry.getKey());
      Inventory lot = chosenLot.get(entry.getKey());
      PricingView pricing =
          lot == null || lot.getPricingId() == null ? null : pricingById.get(lot.getPricingId());
      Map<String, Object> extensionRow = lot == null ? null : extRows.get(lot.getId());
      LabelTarget target =
          new LabelTarget(
              entry.getValue().getCode(),
              source == null ? null : source.product(),
              lot,
              pricing,
              extensionRow,
              source == null ? null : source.poolRow());
      entry.getValue().setValues(resolver.resolve(target, ctx));
    }
    return layout;
  }

  /** A product row's sticker price is the selling price of its newest lot, as before. */
  private static void fillPricesFromNewestLots(
      Map<String, BarcodeLabelsResponse.BarcodeLabelDto> byCode,
      Map<String, LabelSource> sources,
      List<Inventory> lots) {
    Map<String, Inventory> newest = lots.stream()
        .filter(l -> l != null && l.getProductId() != null)
        .collect(Collectors.toMap(
            Inventory::getProductId,
            l -> l,
            BinaryOperator.maxBy(Comparator.comparing(
                Inventory::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))));
    for (Map.Entry<String, BarcodeLabelsResponse.BarcodeLabelDto> entry : byCode.entrySet()) {
      LabelSource source = sources.get(entry.getKey());
      if (source == null || source.product() == null) {
        continue;
      }
      Inventory lot = newest.get(source.product().getId());
      if (lot != null && lot.getSellingPrice() != null) {
        entry.getValue().setPrice(lot.getSellingPrice());
      }
    }
  }

  /** True when some response row for {@code code} is backed by product {@code productId}. */
  private static boolean codeHasProduct(
      Map<String, LabelSource> sources, String code, String productId) {
    if (productId == null) {
      return false;
    }
    for (LabelSource source : sources.values()) {
      if (code.equals(source.code())
          && source.product() != null
          && productId.equals(source.product().getId())) {
        return true;
      }
    }
    return false;
  }

  /** The price is filled from the product's newest lot in {@link #resolveLabelValues}. */
  private static void putProductLabel(
      Map<String, BarcodeLabelsResponse.BarcodeLabelDto> labels,
      Map<String, LabelSource> sources,
      String code,
      Product product) {
    String key = code + "\u0001" + product.getId();
    labels.put(
        key,
        new BarcodeLabelsResponse.BarcodeLabelDto(
            code, product.getName(), product.getCompanyName(), null, product.getId()));
    sources.put(key, new LabelSource(code, product, null));
  }

  /** As {@link #toPoolDto(BarcodePool)}, with the product and sticker text of {@code product}. */
  private static GenerateBarcodesResponse.BarcodePoolItemDto toPoolDto(
      BarcodePool pool, Product product) {
    return new GenerateBarcodesResponse.BarcodePoolItemDto(
        pool.getId(),
        pool.getCode(),
        pool.getStatus(),
        product.getId(),
        pool.getBatchId(),
        product.getName(),
        product.getCompanyName(),
        pool.getLabelPrice(),
        pool.getCreatedAt(),
        BarcodeSource.GENERATED.name(),
        null,
        pool.getDeleteRequestedAt(),
        pool.getDeleteRequestedByName());
  }

  private static GenerateBarcodesResponse.BarcodePoolItemDto toPoolDto(BarcodePool pool) {
    return new GenerateBarcodesResponse.BarcodePoolItemDto(
        pool.getId(),
        pool.getCode(),
        pool.getStatus(),
        pool.getProductId(),
        pool.getBatchId(),
        pool.getLabelName(),
        pool.getLabelCompany(),
        pool.getLabelPrice(),
        pool.getCreatedAt(),
        BarcodeSource.GENERATED.name(),
        null,
        pool.getDeleteRequestedAt(),
        pool.getDeleteRequestedByName());
  }
}
