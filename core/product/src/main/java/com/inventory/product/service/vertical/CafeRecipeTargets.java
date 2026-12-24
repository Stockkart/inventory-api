package com.inventory.product.service.vertical;

import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuChoices;
import com.inventory.pluginengine.menu.MenuDirectLinks;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuRate;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.pluginengine.ref.SellableRef;
import java.util.ArrayList;
import java.util.List;

/**
 * What a recipe can be written for, and which recipes a sold line uses.
 *
 * <pre>
 *   portion of a dish   menu:&lt;itemId&gt;@&lt;portionId&gt;
 *   dish w/o portions   menu:&lt;itemId&gt;
 *   extra option        extra:&lt;groupId&gt;=&lt;optionId&gt;
 * </pre>
 *
 * {@code =} separates group and option because it can never be part of an id ({@link
 * MenuChoices#isValidId}); a {@code .} can. Stock items placed on the menu ({@link
 * MenuDirectLinks#isDirect}) already take their own lot and have no recipe.
 */
public final class CafeRecipeTargets {

  public enum Kind { PORTION, EXTRA }

  /** One recipe slot, with the names the Recipes page shows. */
  public record Target(
      String target, Kind kind, String dishName, String portionName, String groupName, String optionName) {}

  private static final String EXTRA_PREFIX = "extra:";

  private CafeRecipeTargets() {}

  public static String portion(String itemId, String portionId) {
    return portionId == null ? SellableRef.menu(itemId).encode() : SellableRef.menu(itemId, portionId).encode();
  }

  public static String extra(String groupId, String optionId) {
    return EXTRA_PREFIX + groupId + "=" + optionId;
  }

  /** Every recipe slot of the menu: dish portions in menu order, then every extra option. */
  public static List<Target> of(ShopMenu menu) {
    List<Target> out = new ArrayList<>();
    if (menu == null) {
      return out;
    }
    if (menu.getSections() != null) {
      for (MenuSection section : menu.getSections()) {
        if (section == null || section.getItems() == null) {
          continue;
        }
        for (MenuItem item : section.getItems()) {
          if (item == null || item.getId() == null || MenuDirectLinks.isDirect(item)) {
            continue;
          }
          if (item.getRates() == null || item.getRates().isEmpty()) {
            out.add(new Target(portion(item.getId(), null), Kind.PORTION, item.getName(), null, null, null));
            continue;
          }
          for (MenuRate rate : item.getRates()) {
            if (rate != null && rate.getId() != null) {
              out.add(new Target(portion(item.getId(), rate.getId()), Kind.PORTION, item.getName(), rate.getName(), null, null));
            }
          }
        }
      }
    }
    if (menu.getExtraGroups() != null) {
      for (ExtraGroup group : menu.getExtraGroups()) {
        if (group == null || group.getId() == null || group.getOptions() == null) {
          continue;
        }
        for (ExtraOption option : group.getOptions()) {
          if (option != null && option.getId() != null) {
            out.add(new Target(extra(group.getId(), option.getId()), Kind.EXTRA, null, null, group.getName(), option.getName()));
          }
        }
      }
    }
    return out;
  }

  /**
   * The recipes a sold menu line uses: its portion (or dish), then one per chosen extra. Empty for
   * a stock line or a ref that does not parse (it was refused at sale, so there is nothing to take).
   */
  public static List<String> ofLine(String sellableRef) {
    SellableRef ref = SellableRef.parseLenient(sellableRef);
    if (ref == null || !SellableRef.KIND_MENU.equals(ref.kind())) {
      return List.of();
    }
    MenuChoices choices;
    try {
      choices = MenuChoices.parse(ref.variant());
    } catch (IllegalArgumentException e) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    out.add(portion(ref.id(), choices.portion()));
    for (MenuChoices.Choice c : choices.choices()) {
      out.add(extra(c.groupId(), c.optionId()));
    }
    return out;
  }
}
