package com.inventory.pluginengine.menu;

import com.inventory.common.exception.ValidationException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.util.StringUtils;

/** What extra groups look like once stored: ids frozen once, prices never negative. */
public final class ExtraGroups {

  private ExtraGroups() {}

  /**
   * Gives each group and option without an id a slug of its name (a numeric suffix on a
   * collision), keeps every id that already exists whatever the name has become, and refuses a
   * negative price. A null price is zero.
   */
  public static List<ExtraGroup> normalize(List<ExtraGroup> groups) {
    if (groups == null) {
      return null;
    }
    List<ExtraGroup> kept = new ArrayList<>();
    for (ExtraGroup group : groups) {
      if (group != null) {
        kept.add(group);
      }
    }
    Set<String> groupIds = new LinkedHashSet<>();
    for (ExtraGroup group : kept) {
      group.setName(trimToNull(group.getName()));
      group.setId(trimToNull(group.getId()));
      if (group.getId() != null) {
        groupIds.add(group.getId());
      }
    }
    for (ExtraGroup group : kept) {
      if (group.getId() == null) {
        String id = unique(MenuRates.slugify(group.getName()), groupIds);
        group.setId(id);
        groupIds.add(id);
      }
      group.setOptions(normalizeOptions(group.getOptions()));
    }
    return kept;
  }

  /** An option the shop has not switched off; null reads as available. */
  public static boolean isAvailable(ExtraOption option) {
    return option != null && !Boolean.FALSE.equals(option.getAvailable());
  }

  /**
   * True when a group the dish carries is required and fewer options are available than it needs
   * ({@code min}, at least one), so no valid order of the dish exists. An optional group never sells a dish out.
   */
  public static boolean isSoldOut(MenuItem item, Map<String, ExtraGroup> groupsById) {
    if (item == null || item.getExtraGroupIds() == null) {
      return false;
    }
    for (String groupId : item.getExtraGroupIds()) {
      ExtraGroup group = groupsById.get(groupId);
      if (group != null && group.isRequired() && availableCount(group) < Math.max(1, group.getMin())) {
        return true;
      }
    }
    return false;
  }

  private static long availableCount(ExtraGroup group) {
    return group.getOptions() == null
        ? 0
        : group.getOptions().stream().filter(ExtraGroups::isAvailable).count();
  }

  private static List<ExtraOption> normalizeOptions(List<ExtraOption> options) {
    if (options == null) {
      return null;
    }
    List<ExtraOption> kept = new ArrayList<>();
    for (ExtraOption option : options) {
      if (option != null) {
        kept.add(option);
      }
    }
    Set<String> ids = new LinkedHashSet<>();
    for (ExtraOption option : kept) {
      option.setName(trimToNull(option.getName()));
      option.setId(trimToNull(option.getId()));
      if (option.getId() != null) {
        ids.add(option.getId());
      }
      if (option.getPrice() == null) {
        option.setPrice(BigDecimal.ZERO);
      } else if (option.getPrice().signum() < 0) {
        throw new ValidationException("An extra's price cannot be negative");
      }
    }
    for (ExtraOption option : kept) {
      if (option.getId() == null) {
        String id = unique(MenuRates.slugify(option.getName()), ids);
        option.setId(id);
        ids.add(id);
      }
    }
    return kept;
  }

  private static String unique(String base, Set<String> taken) {
    if (!taken.contains(base)) {
      return base;
    }
    for (int suffix = 2; ; suffix++) {
      String candidate = base + "-" + suffix;
      if (!taken.contains(candidate)) {
        return candidate;
      }
    }
  }

  private static String trimToNull(String value) {
    if (!StringUtils.hasText(value)) {
      return null;
    }
    return value.trim();
  }
}
