package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuRate;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.product.service.vertical.CafeRecipeTargets.Kind;
import com.inventory.product.service.vertical.CafeRecipeTargets.Target;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class CafeRecipeTargetsTest {

  static ShopMenu menu() {
    MenuItem pizza = new MenuItem();
    pizza.setId("pizza");
    pizza.setName("Pizza");
    MenuRate half = new MenuRate();
    half.setId("half");
    half.setName("Half");
    half.setPrice(new BigDecimal("150"));
    MenuRate full = new MenuRate();
    full.setId("full");
    full.setName("Full");
    full.setPrice(new BigDecimal("250"));
    pizza.setRates(List.of(half, full));

    MenuItem chai = new MenuItem();
    chai.setId("chai");
    chai.setName("Chai");
    chai.setSellingPrice(new BigDecimal("20"));

    MenuItem cola = new MenuItem();
    cola.setId("cola");
    cola.setName("Cola");
    cola.setSellMode(MenuSellMode.direct);
    cola.setInventoryId("lot-cola");

    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setItems(List.of(pizza, chai, cola));

    ExtraOption thin = new ExtraOption();
    thin.setId("thin");
    thin.setName("Thin crust");
    ExtraGroup crust = new ExtraGroup();
    crust.setId("crust");
    crust.setName("Choose your crust");
    crust.setOptions(List.of(thin));

    ShopMenu menu = new ShopMenu();
    menu.setSections(List.of(section));
    menu.setExtraGroups(List.of(crust));
    return menu;
  }

  @Test
  void portionTargetsAndDishWithoutPortions() {
    List<String> targets = CafeRecipeTargets.of(menu()).stream().map(Target::target).toList();

    assertEquals(List.of("menu:pizza@half", "menu:pizza@full", "menu:chai", "extra:crust=thin"), targets);
    Target half = CafeRecipeTargets.of(menu()).get(0);
    assertEquals(Kind.PORTION, half.kind());
    assertEquals("Pizza", half.dishName());
    assertEquals("Half", half.portionName());
  }

  @Test
  void directStockItemsHaveNoTarget() {
    assertTrue(CafeRecipeTargets.of(menu()).stream().noneMatch(t -> t.target().contains("cola")));
  }

  @Test
  void extraOptionTargetsUseEquals() {
    Target thin = CafeRecipeTargets.of(menu()).get(3);
    assertEquals("extra:crust=thin", CafeRecipeTargets.extra("crust", "thin"));
    assertEquals(Kind.EXTRA, thin.kind());
    assertEquals("Choose your crust", thin.groupName());
    assertEquals("Thin crust", thin.optionName());
  }

  @Test
  void aLineGivesItsPortionAndEveryChosenExtra() {
    assertEquals(
        List.of("menu:pizza@half", "extra:crust=thin", "extra:top=paneer"),
        CafeRecipeTargets.ofLine("menu:pizza@half~crust=thin~top=paneer"));
    assertEquals(List.of("menu:chai", "extra:crust=thin"), CafeRecipeTargets.ofLine("menu:chai@~crust=thin"));
  }

  @Test
  void anOldRefGivesTheDish() {
    assertEquals(List.of("menu:chai"), CafeRecipeTargets.ofLine("menu:chai"));
    assertEquals(List.of("menu:pizza@half"), CafeRecipeTargets.ofLine("menu:pizza@half"));
  }

  @Test
  void aMalformedOrStockRefGivesNothing() {
    assertEquals(List.of(), CafeRecipeTargets.ofLine("inventory:lot-1"));
    assertEquals(List.of(), CafeRecipeTargets.ofLine("menu:x@~top=b~crust=a"));
    assertEquals(List.of(), CafeRecipeTargets.ofLine(null));
    assertEquals(List.of(), CafeRecipeTargets.ofLine("menu:"));
  }
}
