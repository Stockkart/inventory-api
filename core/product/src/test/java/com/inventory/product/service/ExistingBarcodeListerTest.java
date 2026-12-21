package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.UnitConversion;
import com.inventory.product.domain.repository.BarcodePoolRepository;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse.BarcodePoolItemDto;
import com.inventory.product.validation.ProductValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * The Existing list: product barcodes not in the pool, for products with Available above zero
 * (current stock minus open quotation reservations), in four queries whatever the shop size.
 */
@ExtendWith(MockitoExtension.class)
class ExistingBarcodeListerTest {

  private static final String SHOP = "shop-1";

  @Mock private InventoryRepository inventoryRepository;
  @Mock private ProductRepository productRepository;
  @Mock private BarcodePoolRepository barcodePoolRepository;
  @Mock private QuotationService quotationService;
  @Spy private ProductValidator productValidator = new ProductValidator();
  @Spy private PackagingUnitService packagingUnitService = new PackagingUnitService();
  @InjectMocks private ExistingBarcodeLister lister;

  private final List<Inventory> lots = new ArrayList<>();
  /** Every lot, sold-out ones included (only stocked ones come back from the stock query). */
  private final List<Inventory> allLots = new ArrayList<>();
  private final List<Product> products = new ArrayList<>();
  private final Map<String, Integer> quoted = new HashMap<>();
  private final List<BarcodePool> pool = new ArrayList<>();

  @BeforeEach
  void stubQueries() {
    lenient().when(inventoryRepository.findStockedLotSummariesByShopId(SHOP)).thenReturn(lots);
    lenient()
        .when(quotationService.quotedBaseQuantitiesForLots(eq(SHOP), isNull(), anyCollection()))
        .thenReturn(quoted);
    lenient()
        .when(productRepository.findBarcodedByShopIdAndIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(inv -> {
          Collection<?> ids = inv.getArgument(1);
          return products.stream().filter(p -> ids.contains(p.getId())).toList();
        });
    lenient()
        .when(barcodePoolRepository.findByShopIdAndCodeIn(eq(SHOP), anyCollection()))
        .thenReturn(pool);
    lenient()
        .when(productRepository.findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection()))
        .thenAnswer(inv -> {
          Collection<?> codes = inv.getArgument(1);
          return products.stream().filter(p -> codes.contains(p.getBarcode())).toList();
        });
    lenient()
        .when(inventoryRepository.findProductIdsByShopIdAndProductIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(inv -> {
          Collection<?> ids = inv.getArgument(1);
          return allLots.stream().filter(l -> ids.contains(l.getProductId())).toList();
        });
  }

  @Test
  void anInStockProductBarcodeNotInThePoolIsListed() {
    lot("L1", "p1", 5);
    product("p1", "ZANDU BALM", "8901234567890", 1);

    List<BarcodePoolItemDto> rows = lister.list(SHOP, null, 100);

    assertEquals(1, rows.size());
    BarcodePoolItemDto row = rows.get(0);
    assertEquals("8901234567890", row.getCode());
    assertEquals("EXISTING", row.getSource());
    assertEquals("ATTACHED", row.getStatus().name());
    assertEquals("p1", row.getProductId());
    assertEquals("ZANDU BALM", row.getLabelName());
    assertEquals("COMPANY", row.getLabelCompany());
    assertEquals(1, row.getProductCount());
    assertNull(row.getId());
  }

  @Test
  void aProductFullyReservedByOpenQuotationsIsHidden() {
    lot("L1", "p1", 5);
    quoted.put("L1", 5);
    product("p1", "A", "111", 1);

    assertTrue(lister.list(SHOP, null, 100).isEmpty());
  }

  @Test
  void oneLotWithFreeStockKeepsTheProduct() {
    lot("L1", "p1", 3);
    lot("L2", "p1", 2);
    quoted.put("L1", 3);
    product("p1", "A", "111", 1);

    assertEquals(1, lister.list(SHOP, null, 100).size());
  }

  @Test
  void aLotWithoutBaseCountUsesTheDisplayCountTimesTheProductsPackFactor() {
    Inventory old = lot("L1", "p1", 1);
    old.setCurrentBaseCount(null);
    old.setCurrentCount(new BigDecimal("1"));
    quoted.put("L1", 5);
    Product p = product("p1", "STRIP TAB", "111", 1);
    p.setUnitConversions(new UnitConversion("STRIP", 10));

    // 1 strip = 10 tablets, 5 reserved: 5 still available.
    assertEquals(1, lister.list(SHOP, null, 100).size());
  }

  @Test
  void aCodeAlreadyInThePoolIsNotListedEvenWithSurroundingSpaces() {
    lot("L1", "p1", 5);
    product("p1", "A", "  SK3667ABC  ", 1);
    BarcodePool row = new BarcodePool();
    row.setCode("SK3667ABC");
    pool.add(row);

    assertTrue(lister.list(SHOP, null, 100).isEmpty());
  }

  @Test
  void aBlankBarcodeIsNotListed() {
    lot("L1", "p1", 5);
    product("p1", "A", "   ", 1);

    assertTrue(lister.list(SHOP, null, 100).isEmpty());
  }

  @Test
  void aSharedCodeIsOneRowForTheNewestProductWithItsProductCount() {
    lot("L1", "old", 5);
    lot("L2", "new", 5);
    product("old", "OLD NAME", "222", 1);
    product("new", "NEW NAME", "222", 2);

    List<BarcodePoolItemDto> rows = lister.list(SHOP, null, 100);

    assertEquals(1, rows.size());
    assertEquals("new", rows.get(0).getProductId());
    assertEquals("NEW NAME", rows.get(0).getLabelName());
    assertEquals(2, rows.get(0).getProductCount());
  }

  @Test
  void theStickerCountIncludesASoldOutProductSharingTheCodeBecauseItPrintsToo() {
    lot("L1", "instock", 5);
    lot("L2", "soldout", 0);
    product("instock", "IN STOCK", "333", 2);
    product("soldout", "SOLD OUT", "333", 1);
    product("nolot", "NO LOT", "333", 3);

    List<BarcodePoolItemDto> rows = lister.list(SHOP, null, 100);

    assertEquals(1, rows.size());
    assertEquals("instock", rows.get(0).getProductId());
    assertEquals(2, rows.get(0).getProductCount());
  }

  @Test
  void searchFindsASharedCodeByAnyOfItsInStockProducts() {
    lot("L1", "a", 5);
    lot("L2", "b", 5);
    product("a", "OLDER NAME", "444", 1);
    product("b", "NEWER NAME", "444", 2);

    assertEquals(1, lister.list(SHOP, "older", 100).size());
  }

  @Test
  void searchMatchesCodeNameOrCompanyIgnoringCase() {
    lot("L1", "p1", 5);
    lot("L2", "p2", 5);
    product("p1", "Zandu Balm", "111", 1);
    product("p2", "Vicks", "222", 1);

    assertEquals("p1", lister.list(SHOP, "zandu", 100).get(0).getProductId());
    assertEquals("p2", lister.list(SHOP, "222", 100).get(0).getProductId());
    assertEquals(2, lister.list(SHOP, "company", 100).size());
  }

  @Test
  void rowsAreSortedByNameAndCappedAtTheLimit() {
    lot("L1", "p1", 5);
    lot("L2", "p2", 5);
    lot("L3", "p3", 5);
    product("p1", "Charlie", "1", 1);
    product("p2", "alpha", "2", 1);
    product("p3", "Bravo", "3", 1);

    List<BarcodePoolItemDto> rows = lister.list(SHOP, null, 2);

    assertEquals(List.of("alpha", "Bravo"), rows.stream().map(BarcodePoolItemDto::getLabelName).toList());
  }

  @Test
  void noStockedLotsMakesNoOtherQuery() {
    assertTrue(lister.list(SHOP, null, 100).isEmpty());
    verifyNoInteractions(quotationService, productRepository, barcodePoolRepository);
  }

  @Test
  void fiftyProductsStillTakeAFixedNumberOfQueries() {
    for (int i = 0; i < 50; i++) {
      lot("L" + i, "p" + i, 3);
      product("p" + i, "N" + i, "C" + i, 1);
    }

    assertEquals(50, lister.list(SHOP, null, 500).size());
    verify(inventoryRepository, times(1)).findStockedLotSummariesByShopId(SHOP);
    verify(quotationService, times(1)).quotedBaseQuantitiesForLots(eq(SHOP), isNull(), anyCollection());
    verify(productRepository, times(1)).findBarcodedByShopIdAndIdIn(eq(SHOP), anyCollection());
    verify(barcodePoolRepository, times(1)).findByShopIdAndCodeIn(eq(SHOP), anyCollection());
    verify(productRepository, times(1)).findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection());
  }

  private Inventory lot(String id, String productId, int base) {
    Inventory lot = new Inventory();
    lot.setId(id);
    lot.setProductId(productId);
    lot.setCurrentBaseCount(base);
    lot.setCurrentCount(BigDecimal.valueOf(base));
    allLots.add(lot);
    if (base > 0) {
      lots.add(lot);
    }
    return lot;
  }

  private Product product(String id, String name, String barcode, long createdSecond) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(name);
    p.setCompanyName("COMPANY");
    p.setBarcode(barcode);
    p.setCreatedAt(Instant.ofEpochSecond(createdSecond));
    products.add(p);
    return p;
  }
}
