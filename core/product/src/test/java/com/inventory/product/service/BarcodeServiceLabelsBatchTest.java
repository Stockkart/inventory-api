package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import com.inventory.product.domain.repository.BarcodePoolRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.labels.EffectiveLayout;
import com.inventory.product.labels.FieldCatalog;
import com.inventory.product.labels.LabelDataResolver;
import com.inventory.product.labels.LabelExtensionReader;
import com.inventory.product.labels.LabelFieldCatalogService;
import com.inventory.product.labels.LabelLayoutService;
import com.inventory.product.rest.dto.request.BarcodeLabelsRequest;
import com.inventory.product.rest.dto.response.BarcodeLabelsResponse.BarcodeLabelDto;
import com.inventory.product.rest.dto.response.LabelLayoutResponse;
import com.inventory.product.validation.ProductValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Printing many codes reads products, pool rows, lots and prices once for the whole request, not
 * once per code or product; the stickers are the same as before.
 */
@ExtendWith(MockitoExtension.class)
class BarcodeServiceLabelsBatchTest {

  private static final String SHOP = "shop-1";

  @Mock private ProductRepository productRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private BarcodePoolRepository barcodePoolRepository;
  @Mock private ShopRepository shopRepository;
  @Mock private LabelFieldCatalogService catalogService;
  @Mock private LabelLayoutService layoutService;
  @Mock private LabelExtensionReader extensionReader;
  @Mock private LabelDataResolver resolver;
  @Spy private ProductValidator productValidator = new ProductValidator();
  @InjectMocks private BarcodeService barcodeService;

  private final List<Product> products = new ArrayList<>();
  private final List<Inventory> lots = new ArrayList<>();
  private final List<BarcodePool> pool = new ArrayList<>();

  @BeforeEach
  void stubLayoutAndQueries() {
    Shop shop = new Shop();
    lenient().when(shopRepository.findById(SHOP)).thenReturn(Optional.of(shop));
    FieldCatalog catalog = mock(FieldCatalog.class);
    LabelLayoutResponse layout = mock(LabelLayoutResponse.class);
    lenient().when(layout.toEffectiveLayout()).thenReturn(mock(EffectiveLayout.class));
    lenient().when(catalogService.catalog(shop)).thenReturn(catalog);
    lenient().when(layoutService.responseFor(SHOP, catalog)).thenReturn(layout);
    lenient().when(extensionReader.readByInventoryIds(any(), anyCollection())).thenReturn(Map.of());
    lenient().when(resolver.resolve(any(), any())).thenReturn(Map.of());
    lenient()
        .when(productRepository.findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection()))
        .thenAnswer(i -> {
          Collection<?> codes = i.getArgument(1);
          return products.stream().filter(p -> codes.contains(p.getBarcode())).toList();
        });
    lenient()
        .when(productRepository.findAllByShopIdAndIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(i -> {
          Collection<?> ids = i.getArgument(1);
          return products.stream().filter(p -> ids.contains(p.getId())).toList();
        });
    lenient()
        .when(inventoryRepository.findByShopIdAndProductIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(i -> {
          Collection<?> ids = i.getArgument(1);
          return lots.stream().filter(l -> ids.contains(l.getProductId())).toList();
        });
    lenient()
        .when(inventoryRepository.findProductIdsByShopIdAndProductIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(i -> {
          Collection<?> ids = i.getArgument(1);
          return lots.stream().filter(l -> ids.contains(l.getProductId())).toList();
        });
    lenient()
        .when(barcodePoolRepository.findByShopIdAndCodeIn(eq(SHOP), anyCollection()))
        .thenReturn(pool);
  }

  @Test
  void manyCodesAndProductsAreReadWithOneQueryEach() {
    for (int i = 0; i < 5; i++) {
      product("p" + i, "C" + i);
      lot("L" + i, "p" + i, 1, "10");
    }
    product("s1", "SHARED");
    product("s2", "SHARED");
    lot("LS1", "s1", 1, "20");
    lot("LS2", "s2", 1, "30");
    poolRow("SK-FREE");

    List<BarcodeLabelDto> labels =
        barcodeService
            .labels(
                request(List.of("p0", "p1"), List.of("C2", "C3", "C4", "SHARED", "SK-FREE", "NOPE")),
                SHOP)
            .getLabels();

    assertEquals(
        List.of("C0", "C1", "C2", "C3", "C4", "SHARED", "SHARED", "SK-FREE", "NOPE"),
        labels.stream().map(BarcodeLabelDto::getCode).toList());
    verify(productRepository, times(1)).findAllByShopIdAndIdIn(eq(SHOP), anyCollection());
    verify(productRepository, times(1)).findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection());
    verify(barcodePoolRepository, times(1)).findByShopIdAndCodeIn(eq(SHOP), anyCollection());
    verify(inventoryRepository, times(1)).findProductIdsByShopIdAndProductIdIn(eq(SHOP), anyCollection());
    verify(inventoryRepository, times(1)).findByShopIdAndProductIdIn(eq(SHOP), anyCollection());
    verify(productRepository, never()).findByIdAndShopId(anyString(), anyString());
    verify(productRepository, never()).findAllByShopIdAndBarcode(anyString(), anyString());
    verify(barcodePoolRepository, never()).findByShopIdAndCode(anyString(), anyString());
    verify(inventoryRepository, never())
        .findFirstByShopIdAndProductIdOrderByCreatedAtDesc(anyString(), anyString());
  }

  @Test
  void thePriceIsTheNewestLotsSellingPrice() {
    product("p1", "C1");
    lot("old", "p1", 1, "10");
    lot("new", "p1", 2, "12");

    BarcodeLabelDto label =
        barcodeService.labels(request(List.of(), List.of("C1")), SHOP).getLabels().get(0);

    assertEquals(new BigDecimal("12"), label.getPrice());
    assertEquals("NAME C1", label.getName());
  }

  @Test
  void aSharedCodePrintsOnlyTheProductsWithALot() {
    product("orphan", "SHARED");
    product("stocked", "SHARED");
    lot("L1", "stocked", 1, "5");

    List<BarcodeLabelDto> labels =
        barcodeService.labels(request(List.of(), List.of("SHARED")), SHOP).getLabels();

    assertEquals(List.of("stocked"), labels.stream().map(BarcodeLabelDto::getProductId).toList());
  }

  @Test
  void aPoolCodeWithoutAProductPrintsItsStoredText() {
    BarcodePool row = poolRow("SK1");
    row.setLabelName("Shelf A");

    BarcodeLabelDto label =
        barcodeService.labels(request(List.of(), List.of("SK1")), SHOP).getLabels().get(0);

    assertEquals("Shelf A", label.getName());
  }

  private static BarcodeLabelsRequest request(List<String> productIds, List<String> codes) {
    BarcodeLabelsRequest request = new BarcodeLabelsRequest();
    request.setProductIds(productIds);
    request.setCodes(codes);
    return request;
  }

  private void product(String id, String barcode) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName("NAME " + barcode);
    p.setBarcode(barcode);
    products.add(p);
  }

  private void lot(String id, String productId, long createdSecond, String price) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setShopId(SHOP);
    lot.setProductId(productId);
    lot.setCreatedAt(Instant.ofEpochSecond(createdSecond));
    lot.setSellingPrice(new BigDecimal(price));
    lots.add(lot);
  }

  private BarcodePool poolRow(String code) {
    BarcodePool row = new BarcodePool();
    row.setCode(code);
    row.setStatus(BarcodePoolStatus.UNUSED);
    pool.add(row);
    return row;
  }
}
