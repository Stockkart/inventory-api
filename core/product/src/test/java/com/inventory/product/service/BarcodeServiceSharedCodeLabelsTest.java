package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse.BarcodePoolItemDto;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * A code shared by several products shows and prints only the products with a lot, so the empty
 * product a rename left behind (kept alive by an estimate line) neither prints a second sticker
 * ({@link BarcodeService#withLotsWhenShared}) nor gives the Barcodes page its old name
 * ({@link BarcodeService#withStockedProducts}).
 */
@ExtendWith(MockitoExtension.class)
class BarcodeServiceSharedCodeLabelsTest {

  private static final String SHOP = "shop-1";
  private static final String CODE = "SK3667LYA5ZL0W";

  @Mock private InventoryRepository inventoryRepository;
  @Mock private ProductRepository productRepository;
  @InjectMocks private BarcodeService barcodeService;

  @Test
  void aProductWithNoLotIsNotPrintedWhenAnotherProductSharingTheCodeHasOne() {
    Product orphan = product("old", "HYDROGEN PEROXIDE SOLTUION 30%", 1);
    Product stocked = product("new", "HYDROGEN PEROXIDE SOLUTION", 2);
    lotsFor("new");

    assertEquals(List.of(stocked), barcodeService.withLotsWhenShared(List.of(orphan, stocked), SHOP));
  }

  @Test
  void everyProductIsPrintedWhenEachOneHasALot() {
    Product a = product("a", "A", 1);
    Product b = product("b", "B", 2);
    lotsFor("a", "b");

    assertEquals(List.of(a, b), barcodeService.withLotsWhenShared(List.of(a, b), SHOP));
  }

  @Test
  void everyProductIsPrintedWhenNoneHasALotYet() {
    Product a = product("a", "A", 1);
    Product b = product("b", "B", 2);
    lotsFor();

    assertEquals(List.of(a, b), barcodeService.withLotsWhenShared(List.of(a, b), SHOP));
  }

  @Test
  void aSingleProductIsPrintedWithoutAnyQuery() {
    Product only = product("only", "ONLY", 1);

    assertEquals(List.of(only), barcodeService.withLotsWhenShared(List.of(only), SHOP));
    verifyNoInteractions(inventoryRepository);
  }

  @Test
  void aRowAttachedToALotlessProductListsTheStockedProductSharingItsCode() {
    lotsFor("new");
    Product stocked = product("new", "HYDROGEN PEROXIDE SOLUTION", 2);
    when(productRepository.findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection()))
        .thenReturn(List.of(product("old", "HYDROGEN PEROXIDE SOLTUION 30%", 1), stocked));

    BarcodePoolItemDto item =
        barcodeService.withStockedProducts(List.of(row("old", "HYDROGEN PEROXIDE SOLTUION 30%")), SHOP)
            .get(0);

    assertEquals("new", item.getProductId());
    assertEquals("HYDROGEN PEROXIDE SOLUTION", item.getLabelName());
    assertEquals("NUMEX CHEMICAL PRODUCTS", item.getLabelCompany());
  }

  @Test
  void aRowAttachedToAStockedProductIsListedAsStoredWithOneQuery() {
    lotsFor("p1");

    BarcodePoolItemDto item =
        barcodeService.withStockedProducts(List.of(row("p1", "Printed name")), SHOP).get(0);

    assertEquals("p1", item.getProductId());
    assertEquals("Printed name", item.getLabelName());
    verifyNoInteractions(productRepository);
  }

  @Test
  void aLotlessRowWithNoStockedReplacementIsListedAsStored() {
    lotsFor();
    when(productRepository.findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection()))
        .thenReturn(List.of(product("old", "OLD", 1)));

    BarcodePoolItemDto item =
        barcodeService.withStockedProducts(List.of(row("old", "OLD")), SHOP).get(0);

    assertEquals("old", item.getProductId());
    assertEquals("OLD", item.getLabelName());
  }

  @Test
  void anUnusedRowIsListedWithoutAnyQuery() {
    BarcodePool unused = row(null, null);
    unused.setStatus(BarcodePoolStatus.UNUSED);

    assertEquals(CODE, barcodeService.withStockedProducts(List.of(unused), SHOP).get(0).getCode());
    verifyNoInteractions(inventoryRepository, productRepository);
  }

  @Test
  void productsSharingTheStaleCodesAreLoadedInOneQuery() {
    lotsFor();
    when(productRepository.findAllByShopIdAndBarcodeIn(eq(SHOP), anyCollection()))
        .thenReturn(List.of());

    barcodeService.withStockedProducts(List.of(row("old", "OLD"), row("old", "OLD")), SHOP);

    verify(productRepository).findAllByShopIdAndBarcodeIn(SHOP, Set.of(CODE));
  }

  /** Every product-id lookup answers with lots for exactly {@code productIds}. */
  private void lotsFor(String... productIds) {
    Set<String> stocked = Set.of(productIds);
    lenient()
        .when(inventoryRepository.findProductIdsByShopIdAndProductIdIn(eq(SHOP), anyCollection()))
        .thenAnswer(inv -> {
          Collection<String> asked = inv.getArgument(1);
          return asked.stream().filter(stocked::contains).map(id -> {
            Inventory lot = new Inventory();
            lot.setProductId(id);
            return lot;
          }).toList();
        });
  }

  private static BarcodePool row(String productId, String labelName) {
    BarcodePool pool = new BarcodePool();
    pool.setShopId(SHOP);
    pool.setCode(CODE);
    pool.setStatus(BarcodePoolStatus.ATTACHED);
    pool.setProductId(productId);
    pool.setLabelName(labelName);
    pool.setLabelCompany("NUMEX CHEMICAL PRODUCTS");
    return pool;
  }

  private static Product product(String id, String name, long createdSecond) {
    Product p = new Product();
    p.setId(id);
    p.setName(name);
    p.setBarcode(CODE);
    p.setCompanyName("NUMEX CHEMICAL PRODUCTS");
    p.setCreatedAt(Instant.ofEpochSecond(createdSecond));
    return p;
  }
}
