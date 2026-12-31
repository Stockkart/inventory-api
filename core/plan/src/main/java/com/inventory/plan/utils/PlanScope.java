package com.inventory.plan.utils;

import com.inventory.common.constants.VerticalIds;
import org.springframework.util.StringUtils;

/** Which business type a plan or add-on is for. */
public final class PlanScope {

  private PlanScope() {}

  /** An item with no vertical is for every vertical except HR; otherwise only for its own. */
  public static boolean matches(String itemVerticalId, String shopVerticalId) {
    if (!StringUtils.hasText(itemVerticalId)) {
      return !isHr(shopVerticalId);
    }
    return itemVerticalId.equalsIgnoreCase(shopVerticalId);
  }

  public static boolean isHr(String verticalId) {
    return VerticalIds.HR.equalsIgnoreCase(verticalId);
  }
}
