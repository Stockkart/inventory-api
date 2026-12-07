package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.repository.InventoryRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * {@link BarcodeService#withLotsWhenShared}: a code shared by several products prints a sticker
 * only for the products with a lot, so the empty product a rename left behind prints nothing.
 */
@ExtendWith(MockitoExtension.class)
class BarcodeServiceSharedCodeLabelsTest {

  private static final String SHOP = "shop-1";

  @Mock private InventoryRepository inventoryRepository;
  @InjectMocks private BarcodeService barcodeService;

  @Test
  void aProductWithNoLotIsDroppedWhenAnotherProductSharingTheCodeHasOne() {
    Product orphan = product("old");
    Product stocked = product("new");
    hasLot("old", false);
    hasLot("new", true);

    assertEquals(List.of(stocked), barcodeService.withLotsWhenShared(List.of(orphan, stocked), SHOP));
  }

  @Test
  void everyProductIsKeptWhenEachOneHasALot() {
    Product a = product("a");
    Product b = product("b");
    hasLot("a", true);
    hasLot("b", true);

    assertEquals(List.of(a, b), barcodeService.withLotsWhenShared(List.of(a, b), SHOP));
  }

  @Test
  void everyProductIsKeptWhenNoneHasALotYet() {
    Product a = product("a");
    Product b = product("b");
    hasLot("a", false);
    hasLot("b", false);

    assertEquals(List.of(a, b), barcodeService.withLotsWhenShared(List.of(a, b), SHOP));
  }

  @Test
  void aSingleProductIsReturnedWithoutLookingUpItsLots() {
    Product only = product("only");

    assertEquals(List.of(only), barcodeService.withLotsWhenShared(List.of(only), SHOP));
    verify(inventoryRepository, never()).existsByShopIdAndProductId(SHOP, "only");
  }

  private void hasLot(String productId, boolean exists) {
    lenient().when(inventoryRepository.existsByShopIdAndProductId(SHOP, productId)).thenReturn(exists);
  }

  private static Product product(String id) {
    Product p = new Product();
    p.setId(id);
    return p;
  }
}
