package com.inventory.product.rest.dto.request;

import com.inventory.pluginengine.kot.CafeOrderType;
import lombok.Data;

/** Optional body of Print KOT. The lines are never sent: the server works out what is new. */
@Data
public class CafeKotPunchRequest {
  /** Null means dine in. */
  private CafeOrderType orderType;
}
