package com.inventory.product.domain.model;

import com.inventory.pluginengine.kot.CafeOrderType;
import lombok.Data;

/** One line's change at reconcile time. A negative quantity means cancel that many. */
@Data
public class CafeKotPunchDelta {
  private String sellableRef;
  private String name;
  private String department;
  private Integer quantity;
  private String note;
  /** The line's own order type; null when it had none. */
  private CafeOrderType orderType;
}
