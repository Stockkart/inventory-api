package com.inventory.pluginengine.menu;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExtraGroupsSoldOutTest {

  private static ExtraOption option(String id, boolean available) {
    ExtraOption o = new ExtraOption();
    o.setId(id);
    o.setName(id);
    o.setPrice(BigDecimal.ZERO);
    o.setAvailable(available);
    return o;
  }

  private static boolean soldOut(boolean required, int min, ExtraOption... options) {
    ExtraGroup group = new ExtraGroup();
    group.setId("g");
    group.setRequired(required);
    group.setMin(min);
    group.setMax(options.length);
    group.setOptions(new ArrayList<>(List.of(options)));
    MenuItem item = new MenuItem();
    item.setExtraGroupIds(List.of("g"));
    return ExtraGroups.isSoldOut(item, Map.of("g", group));
  }

  @Test
  void aRequiredGroupWithNothingAvailableSellsTheDishOut() {
    assertTrue(soldOut(true, 1, option("a", false), option("b", false)));
  }

  @Test
  void aRequiredGroupWithFewerAvailableOptionsThanItsMinimumSellsTheDishOut() {
    assertTrue(soldOut(true, 2, option("a", true), option("b", false)));
  }

  @Test
  void aRequiredGroupWithEnoughAvailableStaysOrderable() {
    assertFalse(soldOut(true, 2, option("a", true), option("b", true), option("c", false)));
  }

  @Test
  void anOptionalGroupNeverSellsADishOut() {
    assertFalse(soldOut(false, 0, option("a", false)));
  }
}
