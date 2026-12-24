package com.inventory.plugins.cafe;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.pluginengine.menu.ShopMenu;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Extra groups on a cafe menu: what has to be true before they are stored. */
class CafeMenuVerticalValidatorExtrasTest {

  private final CafeMenuVerticalValidator validator = new CafeMenuVerticalValidator();

  @Test
  void aWellFormedMenuPasses() {
    assertDoesNotThrow(() -> validate(List.of(group("crust", true, 1, 1, "thin", "thick")), dish("d1", "Pizza", "crust")));
  }

  @Test
  void duplicateGroupIdIsRefused() {
    ValidationException ex =
        assertThrows(
            ValidationException.class,
            () ->
                validate(
                    List.of(group("crust", false, 0, 1, "a"), group("crust", false, 0, 1, "b")),
                    dish("d1", "Pizza")));
    assertTrue(ex.getMessage().contains("Duplicate extra group id"), ex.getMessage());
  }

  @Test
  void duplicateOptionIdInAGroupIsRefused() {
    ValidationException ex =
        assertThrows(
            ValidationException.class,
            () -> validate(List.of(group("crust", false, 0, 1, "thin", "thin")), dish("d1", "Pizza")));
    assertTrue(ex.getMessage().contains("Duplicate option id"), ex.getMessage());
  }

  @Test
  void minMaxMustFit() {
    // max above option count
    assertRefused(group("g", false, 0, 3, "a", "b"));
    // min above max
    assertRefused(group("g", false, 2, 1, "a", "b"));
    // negative min
    assertRefused(group("g", false, -1, 1, "a", "b"));
    // required with min 0
    assertRefused(group("g", true, 0, 1, "a", "b"));
    // not required with min 1
    assertRefused(group("g", false, 1, 1, "a", "b"));
    // max 0
    assertRefused(group("g", false, 0, 0, "a", "b"));
  }

  @Test
  void aDishCannotNameAMissingGroup() {
    ValidationException ex =
        assertThrows(
            ValidationException.class, () -> validate(List.of(), dish("d1", "Pizza", "ghost")));
    assertTrue(ex.getMessage().contains("Pizza"), ex.getMessage());
  }

  @Test
  void aDishCannotNameAGroupTwice() {
    assertThrows(
        ValidationException.class,
        () ->
            validate(
                List.of(group("crust", false, 0, 1, "a")), dish("d1", "Pizza", "crust", "crust")));
  }

  @Test
  void removingAGroupADishUsesIsRefusedNamingTheDishes() {
    ValidationException ex =
        assertThrows(
            ValidationException.class,
            () ->
                validate(
                    List.of(),
                    dish("d1", "Paneer Tikka", "extra"),
                    dish("d2", "Naan", "extra")));
    assertTrue(ex.getMessage().contains("Paneer Tikka, Naan"), ex.getMessage());
    assertTrue(ex.getMessage().contains("first"), ex.getMessage());
  }

  @Test
  void badIdCharactersAreRefused() {
    for (String bad : List.of("a b", "a\tb", "a,b", "a@b", "a~b", "a=b", " ")) {
      assertRefused(group(bad, false, 0, 1, "ok"));
      assertRefused(group("ok", false, 0, 1, bad));
    }
    assertDoesNotThrow(() -> validate(List.of(group("परत", false, 0, 1, "पतली")), dish("d1", "Pizza")));
    String long60 = "a".repeat(60);
    assertDoesNotThrow(() -> validate(List.of(group(long60, false, 0, 1, long60)), dish("d1", "Pizza")));
  }

  @Test
  void aGroupWithNoOptionsIsRefused() {
    ExtraGroup empty = group("g", false, 0, 1);
    assertRefused(empty);
  }

  @Test
  void aDirectStockItemCannotCarryExtraGroupIds() {
    MenuItem coke = new MenuItem();
    coke.setId("c1");
    coke.setName("Coke");
    coke.setSellMode(MenuSellMode.direct);
    coke.setInventoryId("inv-1");
    coke.setExtraGroupIds(new ArrayList<>(List.of("crust")));
    ValidationException ex =
        assertThrows(
            ValidationException.class,
            () -> validate(List.of(group("crust", false, 0, 1, "a")), coke));
    assertTrue(ex.getMessage().contains("Coke"), ex.getMessage());
  }

  // ---- helpers -----------------------------------------------------------------------------

  private void assertRefused(ExtraGroup group) {
    assertThrows(ValidationException.class, () -> validate(List.of(group), dish("d1", "Pizza")));
  }

  private void validate(List<ExtraGroup> groups, MenuItem... items) {
    ShopMenu menu = new ShopMenu();
    MenuSection section = new MenuSection();
    section.setId("s1");
    section.setTitle("Mains");
    section.setItems(new ArrayList<>(List.of(items)));
    menu.setSections(new ArrayList<>(List.of(section)));
    menu.setExtraGroups(new ArrayList<>(groups));
    validator.validate(menu, null, "shop-1");
  }

  private static MenuItem dish(String id, String name, String... groupIds) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(name);
    item.setSellMode(MenuSellMode.menu);
    item.setSellingPrice(BigDecimal.TEN);
    item.setExtraGroupIds(groupIds.length == 0 ? null : new ArrayList<>(List.of(groupIds)));
    return item;
  }

  private static ExtraGroup group(String id, boolean required, int min, int max, String... options) {
    ExtraGroup group = new ExtraGroup();
    group.setId(id);
    group.setName("Group " + id);
    group.setRequired(required);
    group.setMin(min);
    group.setMax(max);
    List<ExtraOption> list = new ArrayList<>();
    for (String optionId : options) {
      ExtraOption option = new ExtraOption();
      option.setId(optionId);
      option.setName("Option " + optionId);
      option.setPrice(BigDecimal.ZERO);
      list.add(option);
    }
    group.setOptions(list);
    return group;
  }
}
