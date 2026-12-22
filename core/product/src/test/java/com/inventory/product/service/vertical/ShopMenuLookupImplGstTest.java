package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ShopMenuLookupImplGstTest {

  private ShopMenuRepository menus;
  private ShopRepository shops;
  private ShopMenuLookupImpl lookup;

  @BeforeEach
  void setUp() {
    menus = mock(ShopMenuRepository.class);
    shops = mock(ShopRepository.class);
    lookup = new ShopMenuLookupImpl(menus, shops);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById("shop-1")).thenReturn(Optional.of(shop));
  }

  private void menuWith(Boolean choice) {
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setMenuPricesIncludeGst(choice);
    when(menus.findByShopIdAndVerticalId("shop-1", "cafe")).thenReturn(Optional.of(doc));
  }

  @Test
  void noChoiceNoMenuUnknownShopAllReadAsInclusive() {
    menuWith(null);
    assertTrue(lookup.menuPricesIncludeGst("shop-1"));
    when(menus.findByShopIdAndVerticalId("shop-1", "cafe")).thenReturn(Optional.empty());
    assertTrue(lookup.menuPricesIncludeGst("shop-1"));
    assertTrue(lookup.menuPricesIncludeGst("nobody"));
    assertTrue(lookup.menuPricesIncludeGst(null));
  }

  @Test
  void anExplicitChoiceIsReturned() {
    menuWith(false);
    assertFalse(lookup.menuPricesIncludeGst("shop-1"));
    menuWith(true);
    assertTrue(lookup.menuPricesIncludeGst("shop-1"));
  }
}
