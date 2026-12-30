package com.inventory.plugins.cafe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.pluginengine.capabilities.NavItemDef;
import java.util.List;
import org.junit.jupiter.api.Test;

class CafeUiContributorTest {

  @Test
  void recipesSitsRightAfterMenu() {
    List<NavItemDef> nav = new CafeUiContributor().contribute(null).getNavigation();
    List<String> ids = nav.stream().map(NavItemDef::getId).toList();

    int recipes = ids.indexOf("cafe-recipes");
    assertEquals(ids.indexOf("menu-admin") + 1, recipes, ids.toString());
    assertEquals("Recipes", nav.get(recipes).getLabel());
    assertEquals("/dashboard/cafe-recipes", nav.get(recipes).getPath());
  }

  @Test
  void tableOrdersIsCalledDineIn() {
    List<NavItemDef> nav = new CafeUiContributor().contribute(null).getNavigation();

    assertEquals(
        "Dine In",
        nav.stream().filter(n -> n.getId().equals("cafe-orders")).findFirst().orElseThrow().getLabel());
  }

  @Test
  void throwAwayAndCountFollowRecipes() {
    List<NavItemDef> nav = new CafeUiContributor().contribute(null).getNavigation();
    List<String> ids = nav.stream().map(NavItemDef::getId).toList();

    int throwAway = ids.indexOf("cafe-throw-away");
    assertEquals(ids.indexOf("cafe-recipes") + 1, throwAway, ids.toString());
    assertEquals("Throw away", nav.get(throwAway).getLabel());
    assertEquals("/dashboard/cafe-throw-away", nav.get(throwAway).getPath());
    assertEquals("Count", nav.get(throwAway + 1).getLabel());
    assertEquals("cafe-count", nav.get(throwAway + 1).getId());
    assertEquals("/dashboard/cafe-count", nav.get(throwAway + 1).getPath());
  }
}
