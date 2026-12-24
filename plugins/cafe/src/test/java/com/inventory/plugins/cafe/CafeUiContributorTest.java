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
}
