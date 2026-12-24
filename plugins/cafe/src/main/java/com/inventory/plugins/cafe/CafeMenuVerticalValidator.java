package com.inventory.plugins.cafe;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.ExtraOption;
import com.inventory.pluginengine.menu.MenuChoices;
import com.inventory.pluginengine.menu.MenuDirectLinks;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuRate;
import com.inventory.pluginengine.menu.MenuRates;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.MenuSellMode;
import com.inventory.pluginengine.menu.MenuVerticalValidator;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.pluginengine.schema.VerticalSchema;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class CafeMenuVerticalValidator implements MenuVerticalValidator {

  @Override
  public String getVerticalId() {
    return "cafe";
  }

  @Override
  public void validate(ShopMenu menu, VerticalSchema schema, String shopId) {
    if (menu == null) {
      throw new ValidationException("Menu is required");
    }
    Set<String> groupIds = validateGroups(menu.getExtraGroups());
    if (menu.getSections() == null || menu.getSections().isEmpty()) {
      return;
    }
    Set<String> itemIds = new HashSet<>();
    // group id -> names of the dishes that carry it, to refuse dropping a group a dish uses.
    Map<String, List<String>> usedBy = new LinkedHashMap<>();
    // inventoryId -> title of the section that already places it: a lot is placed once.
    Map<String, String> linkedIn = new HashMap<>();
    for (MenuSection section : menu.getSections()) {
      if (section == null || section.getItems() == null) {
        continue;
      }
      String sectionTitle =
          StringUtils.hasText(section.getTitle()) ? section.getTitle().trim() : "another section";
      for (MenuItem item : section.getItems()) {
        validateItem(item, itemIds, linkedIn, sectionTitle);
        recordGroupUse(item, groupIds, usedBy);
      }
    }
    usedBy.forEach(
        (groupId, dishes) -> {
          if (!groupIds.contains(groupId)) {
            throw new ValidationException(
                "Remove the extra group \"" + groupId + "\" from " + String.join(", ", dishes) + " first");
          }
        });
  }

  /** The dishes naming each group; a stock lot may not name any, nor a dish the same group twice. */
  private static void recordGroupUse(
      MenuItem item, Set<String> groupIds, Map<String, List<String>> usedBy) {
    if (item == null || item.getExtraGroupIds() == null || item.getExtraGroupIds().isEmpty()) {
      return;
    }
    String name = item.getName() == null ? item.getId() : item.getName().trim();
    if (MenuDirectLinks.isDirect(item)) {
      throw new ValidationException(name + " is stock, so it cannot have extras");
    }
    Set<String> seen = new HashSet<>();
    for (String groupId : item.getExtraGroupIds()) {
      if (!StringUtils.hasText(groupId) || !seen.add(groupId.trim())) {
        throw new ValidationException(name + " names an extra group twice or blank");
      }
      usedBy.computeIfAbsent(groupId.trim(), k -> new ArrayList<>()).add(name);
    }
  }

  /**
   * Ids unique and safe to put in a ref; each group has options with unique ids; {@code 0 <= min
   * <= max <= options}, {@code max >= 1}, and {@code required} exactly when {@code min >= 1}.
   * Returns the group ids.
   */
  private static Set<String> validateGroups(List<ExtraGroup> groups) {
    Set<String> groupIds = new HashSet<>();
    if (groups == null) {
      return groupIds;
    }
    for (ExtraGroup group : groups) {
      if (group == null || !MenuChoices.isValidId(group.getId())) {
        throw new ValidationException("Each extra group needs an id without spaces or @ , ~ =");
      }
      String id = group.getId().trim();
      if (!groupIds.add(id)) {
        throw new ValidationException("Duplicate extra group id: " + id);
      }
      if (!StringUtils.hasText(group.getName())) {
        throw new ValidationException("Extra group name is required: " + id);
      }
      List<ExtraOption> options = group.getOptions();
      if (options == null || options.isEmpty()) {
        throw new ValidationException("Extra group " + group.getName().trim() + " needs at least one option");
      }
      Set<String> optionIds = new HashSet<>();
      for (ExtraOption option : options) {
        if (option == null || !MenuChoices.isValidId(option.getId())) {
          throw new ValidationException(
              "Each option of " + group.getName().trim() + " needs an id without spaces or @ , ~ =");
        }
        if (!optionIds.add(option.getId().trim())) {
          throw new ValidationException(
              "Duplicate option id in " + group.getName().trim() + ": " + option.getId().trim());
        }
        if (!StringUtils.hasText(option.getName())) {
          throw new ValidationException("Option name is required in " + group.getName().trim());
        }
      }
      if (group.getMin() < 0
          || group.getMax() < 1
          || group.getMin() > group.getMax()
          || group.getMax() > options.size()) {
        throw new ValidationException(
            "Extra group " + group.getName().trim() + ": choose between min and max of its options");
      }
      if (group.isRequired() != (group.getMin() >= 1)) {
        throw new ValidationException(
            "Extra group " + group.getName().trim() + ": required means at least one choice, and the other way round");
      }
    }
    return groupIds;
  }

  private static void validateItem(
      MenuItem item, Set<String> itemIds, Map<String, String> linkedIn, String sectionTitle) {
    if (item == null) {
      return;
    }
    if (!StringUtils.hasText(item.getId())) {
      throw new ValidationException("Each menu item must have an id");
    }
    if (!itemIds.add(item.getId().trim())) {
      throw new ValidationException("Duplicate menu item id: " + item.getId());
    }
    if (!StringUtils.hasText(item.getName())) {
      throw new ValidationException("Menu item name is required for id: " + item.getId());
    }
    if (MenuDirectLinks.isDirect(item)) {
      // A placed stock lot: the lot owns the price, so there is none to check here.
      if (!StringUtils.hasText(item.getInventoryId())) {
        throw new ValidationException("Pick a stock item for " + item.getName());
      }
      String where = linkedIn.putIfAbsent(item.getInventoryId().trim(), sectionTitle);
      if (where != null) {
        throw new ValidationException(item.getName().trim() + " is already in " + where);
      }
    } else if (MenuRates.isPortioned(item)) {
      // The portions ARE the price. sellingPrice was normalised to null on the way in, and
      // demanding a positive one here would make a portioned item unsaveable.
      validateRates(item);
    } else if (item.getSellingPrice() == null
        || item.getSellingPrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new ValidationException("Menu item selling price must be positive for: " + item.getName());
    }
    if (item.getSellMode() == null) {
      item.setSellMode(MenuSellMode.menu);
    }
    if (item.getAvailable() == null) {
      item.setAvailable(Boolean.TRUE);
    }
  }

  /**
   * Per portion: an id, a name, and a price worth charging. Ids unique within the item because
   * the id is what a {@code sellableRef} names, and two portions answering to one id would make
   * which one was sold a coin toss. Names unique case-insensitively after trimming, because a
   * picker showing "Half" twice is a picker a cashier cannot use -- while the shop's own casing
   * is kept exactly as typed, since comparison is not rewriting.
   */
  private static void validateRates(MenuItem item) {
    Set<String> rateIds = new HashSet<>();
    Set<String> rateNames = new HashSet<>();
    for (MenuRate rate : item.getRates()) {
      if (rate == null) {
        throw new ValidationException("A portion of " + item.getName() + " is empty");
      }
      if (!StringUtils.hasText(rate.getId())) {
        throw new ValidationException("Each portion of " + item.getName() + " must have an id");
      }
      if (!StringUtils.hasText(rate.getName())) {
        throw new ValidationException(
            "Portion name is required for " + item.getName() + " portion: " + rate.getId());
      }
      if (rate.getPrice() == null || rate.getPrice().compareTo(BigDecimal.ZERO) <= 0) {
        throw new ValidationException(
            "Portion price must be positive for " + item.getName() + ": " + rate.getName().trim());
      }
      if (!rateIds.add(rate.getId().trim())) {
        throw new ValidationException(
            "Duplicate portion id on " + item.getName() + ": " + rate.getId().trim());
      }
      if (!rateNames.add(rate.getName().trim().toLowerCase(Locale.ROOT))) {
        throw new ValidationException(
            "Duplicate portion name on " + item.getName() + ": " + rate.getName().trim());
      }
    }
  }
}
