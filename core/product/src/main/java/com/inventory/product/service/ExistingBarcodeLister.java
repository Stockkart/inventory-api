package com.inventory.product.service;

import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import com.inventory.product.domain.model.enums.BarcodeSource;
import com.inventory.product.domain.repository.BarcodePoolRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse.BarcodePoolItemDto;
import com.inventory.product.utils.LotStock;
import com.inventory.product.validation.ProductValidator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The Barcodes page "Existing" list: barcodes saved on products (manufacturer codes typed on
 * Product Entry) that are not in {@code barcode_pool}, for products with Available above zero.
 * Available is the sell screen's number: each lot's current base stock minus what open
 * quotations reserve from it. At most six queries whatever the shop size; nothing is written.
 */
@Service
public class ExistingBarcodeLister {

  @Autowired private InventoryRepository inventoryRepository;
  @Autowired private ProductRepository productRepository;
  @Autowired private BarcodePoolRepository barcodePoolRepository;
  @Autowired private QuotationService quotationService;
  @Autowired private ProductValidator productValidator;
  @Autowired private PackagingUnitService packagingUnitService;

  /** One row per code, sorted by product name, at most {@code limit} rows. */
  public List<BarcodePoolItemDto> list(String shopId, String q, int limit) {
    List<Inventory> lots = inventoryRepository.findStockedLotSummariesByShopId(shopId);
    if (lots.isEmpty()) {
      return List.of();
    }
    Map<String, Integer> reserved =
        quotationService.quotedBaseQuantitiesForLots(
            shopId, null, lots.stream().map(Inventory::getId).toList());
    Map<String, List<Inventory>> lotsByProduct =
        lots.stream()
            .filter(l -> StringUtils.hasText(l.getProductId()))
            .collect(Collectors.groupingBy(Inventory::getProductId));
    List<Product> barcoded =
        productRepository.findBarcodedByShopIdAndIdIn(shopId, lotsByProduct.keySet());

    Map<String, List<Product>> inStockByCode = new LinkedHashMap<>();
    for (Product product : barcoded) {
      String code = productValidator.normalizeBarcode(product.getBarcode());
      if (code != null && available(lotsByProduct.get(product.getId()), product, reserved) > 0) {
        inStockByCode.computeIfAbsent(code, c -> new ArrayList<>()).add(product);
      }
    }
    if (inStockByCode.isEmpty()) {
      return List.of();
    }
    Set<String> inPool =
        barcodePoolRepository.findByShopIdAndCodeIn(shopId, inStockByCode.keySet()).stream()
            .map(BarcodePool::getCode)
            .collect(Collectors.toSet());

    inStockByCode.keySet().removeAll(inPool);
    if (inStockByCode.isEmpty()) {
      return List.of();
    }
    Map<String, Integer> printed = stickersPerCode(shopId, inStockByCode, lotsByProduct.keySet());

    String needle = StringUtils.hasText(q) ? q.trim().toLowerCase(Locale.ROOT) : null;
    Comparator<Product> newest =
        Comparator.comparing(
            Product::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()));
    List<BarcodePoolItemDto> rows = new ArrayList<>();
    for (Map.Entry<String, List<Product>> entry : inStockByCode.entrySet()) {
      String code = entry.getKey();
      if (needle == null || entry.getValue().stream().anyMatch(p -> matches(needle, code, p))) {
        Product product = entry.getValue().stream().max(newest).orElseThrow();
        rows.add(toRow(code, product, printed.getOrDefault(code, entry.getValue().size())));
      }
    }
    rows.sort(
        Comparator.comparing(
            BarcodePoolItemDto::getLabelName,
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
    return rows.size() > limit ? List.copyOf(rows.subList(0, limit)) : rows;
  }

  /**
   * Stickers a code prints: printing ({@code BarcodeService#labels}) makes one per product
   * carrying the code that has any lot, sold-out ones included. Products with stock are known
   * already; the others are checked with two queries for all codes.
   */
  private Map<String, Integer> stickersPerCode(
      String shopId, Map<String, List<Product>> inStockByCode, Set<String> stockedProductIds) {
    List<Product> sharing = productRepository.findAllByShopIdAndBarcodeIn(shopId, inStockByCode.keySet());
    List<String> notStocked =
        sharing.stream().map(Product::getId).filter(id -> !stockedProductIds.contains(id)).toList();
    Set<String> withLots = notStocked.isEmpty() ? Set.of()
        : inventoryRepository.findProductIdsByShopIdAndProductIdIn(shopId, notStocked).stream()
            .map(Inventory::getProductId)
            .collect(Collectors.toSet());
    Map<String, Integer> counts = new HashMap<>();
    for (Product product : sharing) {
      String code = productValidator.normalizeBarcode(product.getBarcode());
      if (code != null
          && (stockedProductIds.contains(product.getId()) || withLots.contains(product.getId()))) {
        counts.merge(code, 1, Integer::sum);
      }
    }
    return counts;
  }

  /** Sum over the product's lots of max(0, current base stock − reserved). */
  private int available(List<Inventory> lots, Product product, Map<String, Integer> reserved) {
    if (lots == null) {
      return 0;
    }
    Integer unitsPerPack = packagingUnitService.resolveUnitsPerPack(product.getUnitConversions());
    int total = 0;
    for (Inventory lot : lots) {
      int base =
          LotStock.currentBase(
              lot.getCurrentBaseCount(),
              lot.getCurrentCount(),
              product.getUnitConversions(),
              unitsPerPack);
      total += Math.max(0, base - reserved.getOrDefault(lot.getId(), 0));
    }
    return total;
  }

  private static boolean matches(String needle, String code, Product product) {
    return contains(code, needle)
        || contains(product.getName(), needle)
        || contains(product.getCompanyName(), needle);
  }

  private static boolean contains(String value, String needle) {
    return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
  }

  private static BarcodePoolItemDto toRow(String code, Product product, int productCount) {
    BarcodePoolItemDto row = new BarcodePoolItemDto();
    row.setCode(code);
    row.setStatus(BarcodePoolStatus.ATTACHED);
    row.setProductId(product.getId());
    row.setLabelName(product.getName());
    row.setLabelCompany(product.getCompanyName());
    row.setSource(BarcodeSource.EXISTING.name());
    row.setProductCount(productCount);
    return row;
  }
}
