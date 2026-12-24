package com.inventory.plugins.cafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.pluginengine.cart.CartBuildContext;
import com.inventory.pluginengine.cart.CartLineInput;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.integration.InventoryCartLookup;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.plugins.cafe.repository.CafeInventoryExtensionRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A menu line freezes the shop's "menu prices include GST" choice the moment it is added. */
class CafeMenuCartLineContributorGstTest {

  private static final String SHOP_ID = "shop-1";

  private ShopMenuLookup shopMenuLookup;
  private CafeMenuCartLineContributor contributor;

  @BeforeEach
  void setUp() {
    shopMenuLookup = mock(ShopMenuLookup.class);
    contributor =
        new CafeMenuCartLineContributor(
            shopMenuLookup,
            mock(InventoryCartLookup.class),
            mock(CafeInventoryExtensionRepository.class));
    coffee = new MenuItem();
    coffee.setId("coffee");
    coffee.setName("Cold Coffee");
    coffee.setSellingPrice(new BigDecimal("120"));
    coffee.setCgst("2.5");
    coffee.setSgst("2.5");
    coffee.setAvailable(true);
    
  }

  private MenuItem coffee;

  private CartLineSnapshot lineAdded() {
    return contributor
        .buildLines(
            List.of(CartLineInput.builder().sellableRef("menu:coffee").quantity(2).build()),
            CartBuildContext.builder().shopId(SHOP_ID).build())
        .get(0);
  }

  @Test
  void inclusiveShopFreezesTrueOnTheLine() {
    CartMenus.stub(shopMenuLookup, SHOP_ID, true, List.of(), coffee);
    assertEquals(Boolean.TRUE, lineAdded().getPriceIncludesGst());
  }

  @Test
  void exclusiveShopFreezesFalseOnTheLine() {
    CartMenus.stub(shopMenuLookup, SHOP_ID, false, List.of(), coffee);
    assertEquals(Boolean.FALSE, lineAdded().getPriceIncludesGst());
  }

  @Test
  void inclusiveShopLineTotalIsThePriceTimesQuantityWithNoGstAddedOnTop() {
    CartMenus.stub(shopMenuLookup, SHOP_ID, true, List.of(), coffee);
    assertEquals(new BigDecimal("240.00"), lineAdded().getTotalAmount());
  }

  @Test
  void exclusiveShopLineTotalAddsTheGstOnTopOfThePrice() {
    CartMenus.stub(shopMenuLookup, SHOP_ID, false, List.of(), coffee);
    assertEquals(new BigDecimal("252.00"), lineAdded().getTotalAmount());
  }
}
