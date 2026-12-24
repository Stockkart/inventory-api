package com.inventory.plugins.cafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.cart.CartBuildContext;
import com.inventory.pluginengine.cart.CartExtra;
import com.inventory.pluginengine.cart.CartLineAmountCalculator;
import com.inventory.pluginengine.cart.CartLineInput;
import com.inventory.pluginengine.cart.CartLineSnapshot;
import com.inventory.pluginengine.integration.InventoryCartLookup;
import com.inventory.pluginengine.integration.ShopMenuLookup;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuRate;
import com.inventory.plugins.cafe.repository.CafeInventoryExtensionRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Extras on a menu line: the price comes from the menu, the rules come from the group, and a
 * takeback never depends on any of it still existing.
 */
class CafeMenuCartLineContributorExtrasTest {

  private static final String SHOP_ID = "shop-1";
  private static final String RELOAD = "This dish has changed. Reload the menu.";

  private ShopMenuLookup lookup;
  private CafeMenuCartLineContributor contributor;
  private List<ExtraGroup> groups;

  @BeforeEach
  void setUp() {
    lookup = mock(ShopMenuLookup.class);
    contributor =
        new CafeMenuCartLineContributor(
            lookup, mock(InventoryCartLookup.class), mock(CafeInventoryExtensionRepository.class));
    groups =
        List.of(
            group("crust", true, 1, 1, option("thin", "Thin crust", "0", true), option("thick", "Thick crust", "20", true)),
            group(
                "top",
                false,
                0,
                2,
                option("paneer", "Paneer", "40", true),
                option("olives", "Olives", "30", true),
                option("corn", "Corn", "25", false),
                option("mushroom", "Mushroom", "35", true)),
            group("sauce", true, 2, 3, option("a", "Mayo", "0", true), option("b", "Mint", "0", true), option("c", "Tomato", "0", true)),
            group("base", true, 1, 1, option("x", "Unavailable base", "0", false)));
    stubMenu(true, pizza(), plain(), portioned(), wrap(), locked());
  }

  @Test
  void optionPricesAreAddedToTheUnitPrice() {
    CartLineSnapshot line = build("menu:pz@~crust=thin~top=paneer", 2);

    assertEquals(0, new BigDecimal("240").compareTo(line.getPriceToRetail()));
    assertEquals(0, new BigDecimal("240").compareTo(line.getMaximumRetailPrice()));
    BigDecimal expected =
        CartLineAmountCalculator.lineTotal(new BigDecimal("240"), null, BigDecimal.valueOf(2), "2.5", "2.5");
    assertEquals(0, expected.compareTo(line.getTotalAmount()));
  }

  @Test
  void aPortionPlusOptionsIsPricedFromBoth() {
    CartLineSnapshot line = build("menu:bc@half~top=paneer", 1);

    assertEquals(0, new BigDecimal("220").compareTo(line.getPriceToRetail()));
    assertEquals("Butter Chicken (Half)", line.getName());
  }

  @Test
  void gstInclusiveShopStaysInclusive() {
    assertEquals(Boolean.TRUE, build("menu:pz@~crust=thin", 1).getPriceIncludesGst());
    stubMenu(false, pizza());
    assertEquals(Boolean.FALSE, build("menu:pz@~crust=thin", 1).getPriceIncludesGst());
  }

  @Test
  void requiredGroupMustBeChosen() {
    ValidationException refused = assertThrows(ValidationException.class, () -> build("menu:pz", 1));
    assertEquals(RELOAD, refused.getMessage());
  }

  @Test
  void optionalGroupMayBeEmpty() {
    CartLineSnapshot line = build("menu:pz@~crust=thick", 1);

    assertEquals(0, new BigDecimal("220").compareTo(line.getPriceToRetail()));
    assertEquals(1, line.getExtras().size());
  }

  @Test
  void maxIsEnforced() {
    assertThrows(
        ValidationException.class,
        () -> build("menu:pz@~crust=thin~top=mushroom~top=olives~top=paneer", 1));
  }

  @Test
  void minIsEnforced() {
    ValidationException refused =
        assertThrows(ValidationException.class, () -> build("menu:wr@~sauce=a", 1));
    assertEquals(RELOAD, refused.getMessage());
    assertEquals(2, build("menu:wr@~sauce=a~sauce=b", 1).getExtras().size());
  }

  @Test
  void anUnavailableOptionIsRefused() {
    ValidationException refused =
        assertThrows(ValidationException.class, () -> build("menu:pz@~crust=thin~top=corn", 1));
    assertTrue(refused.getMessage().contains("Corn"), refused.getMessage());
  }

  @Test
  void anOptionNotInTheGroupIsRefused() {
    assertThrows(ValidationException.class, () -> build("menu:pz@~crust=paneer", 1));
  }

  @Test
  void aGroupTheDishDoesNotCarryIsRefused() {
    assertThrows(ValidationException.class, () -> build("menu:plain@~crust=thin", 1));
    assertThrows(ValidationException.class, () -> build("menu:pz@~crust=thin~sauce=a", 1));
  }

  @Test
  void aDishWithOnlyUnavailableRequiredOptionsIsRefusedAsSoldOut() {
    ValidationException refused =
        assertThrows(ValidationException.class, () -> build("menu:lk@~base=x", 1));
    assertTrue(refused.getMessage().contains("not available"), refused.getMessage());
    ValidationException none = assertThrows(ValidationException.class, () -> build("menu:lk", 1));
    assertTrue(none.getMessage().contains("not available"), none.getMessage());
  }

  @Test
  void takebackSurvivesDeletedOptionGroupAndPortion() {
    CartLineSnapshot line = build("menu:pz@gone~ghost=none~top=deleted", -1);

    assertEquals("Pizza", line.getName());
    assertNull(line.getExtras());
    assertEquals(BigDecimal.valueOf(-1), line.getQuantity());
  }

  @Test
  void nameStaysTheDishNameAndSnapshotExtrasAreInGroupThenOptionOrder() {
    CartLineSnapshot line = build("menu:pz@~crust=thin~top=olives~top=paneer", 1);

    assertEquals("Pizza", line.getName());
    List<String> names = line.getExtras().stream().map(CartExtra::name).toList();
    assertEquals(List.of("Thin crust", "Olives", "Paneer"), names);
    CartExtra paneer = line.getExtras().get(2);
    assertEquals("top", paneer.groupId());
    assertEquals("Toppings", paneer.groupName());
    assertEquals("paneer", paneer.optionId());
    assertEquals(0, new BigDecimal("40").compareTo(paneer.price()));
    assertEquals("menu:pz@~crust=thin~top=olives~top=paneer", line.getSellableRef());
  }

  @Test
  void reorderingTheDishsGroupsChangesNothing() {
    BigDecimal before = build("menu:pz@~crust=thin~top=paneer", 1).getPriceToRetail();
    MenuItem reversed = pizza();
    reversed.setExtraGroupIds(new ArrayList<>(List.of("top", "crust")));
    stubMenu(true, reversed);

    CartLineSnapshot after = build("menu:pz@~crust=thin~top=paneer", 1);

    assertEquals(0, before.compareTo(after.getPriceToRetail()));
    assertEquals("menu:pz@~crust=thin~top=paneer", after.getSellableRef());
  }

  @Test
  void oldRefsPriceAsBefore() {
    assertEquals(0, new BigDecimal("100").compareTo(build("menu:plain", 1).getPriceToRetail()));
    assertEquals(0, new BigDecimal("180").compareTo(build("menu:bc@half", 1).getPriceToRetail()));
    assertNull(build("menu:plain", 1).getExtras());
  }

  @Test
  void anUnsortedRepeatedOrMalformedChoiceIsRefused() {
    assertThrows(ValidationException.class, () -> build("menu:pz@~top=paneer~crust=thin", 1));
    assertThrows(ValidationException.class, () -> build("menu:pz@~crust=thin~crust=thin", 1));
    assertThrows(ValidationException.class, () -> build("menu:pz@~crust", 1));
  }

  @Test
  void buildLinesReadsTheMenuOnce() {
    contributor.buildLines(
        List.of(
            CartLineInput.builder().sellableRef("menu:plain").quantity(1).build(),
            CartLineInput.builder().sellableRef("menu:pz@~crust=thin").quantity(1).build(),
            CartLineInput.builder().sellableRef("menu:bc@half").quantity(1).build()),
        CartBuildContext.builder().shopId(SHOP_ID).build());

    verify(lookup, times(1)).menuForCart(SHOP_ID);
  }

  // ---- helpers -----------------------------------------------------------------------------

  private void stubMenu(boolean includeGst, MenuItem... items) {
    CartMenus.stub(lookup, SHOP_ID, includeGst, groups, items);
  }

  private CartLineSnapshot build(String ref, int qty) {
    return contributor
        .buildLines(
            List.of(CartLineInput.builder().sellableRef(ref).quantity(qty).build()),
            CartBuildContext.builder().shopId(SHOP_ID).build())
        .get(0);
  }

  private static MenuItem pizza() {
    MenuItem item = base("pz", "Pizza", "200");
    item.setCgst("2.5");
    item.setSgst("2.5");
    item.setExtraGroupIds(new ArrayList<>(List.of("crust", "top")));
    return item;
  }

  private static MenuItem plain() {
    return base("plain", "Plain", "100");
  }

  private static MenuItem wrap() {
    MenuItem item = base("wr", "Wrap", "90");
    item.setExtraGroupIds(new ArrayList<>(List.of("sauce")));
    return item;
  }

  private static MenuItem locked() {
    MenuItem item = base("lk", "Locked", "90");
    item.setExtraGroupIds(new ArrayList<>(List.of("base")));
    return item;
  }

  private static MenuItem portioned() {
    MenuItem item = base("bc", "Butter Chicken", null);
    item.setSellingPrice(null);
    MenuRate half = new MenuRate();
    half.setId("half");
    half.setName("Half");
    half.setPrice(new BigDecimal("180"));
    item.setRates(new ArrayList<>(List.of(half)));
    item.setExtraGroupIds(new ArrayList<>(List.of("top")));
    return item;
  }

  private static MenuItem base(String id, String name, String price) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(name);
    item.setAvailable(true);
    item.setSellingPrice(price == null ? null : new BigDecimal(price));
    return item;
  }

  private static ExtraGroup group(
      String id, boolean required, int min, int max, ExtraOption... options) {
    ExtraGroup group = new ExtraGroup();
    group.setId(id);
    group.setName(id.equals("top") ? "Toppings" : id);
    group.setRequired(required);
    group.setMin(min);
    group.setMax(max);
    group.setOptions(new ArrayList<>(List.of(options)));
    return group;
  }

  private static ExtraOption option(String id, String name, String price, boolean available) {
    ExtraOption option = new ExtraOption();
    option.setId(id);
    option.setName(name);
    option.setPrice(new BigDecimal(price));
    option.setAvailable(available);
    return option;
  }
}
