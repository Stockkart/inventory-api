package com.inventory.product.rest.dto.request;

import lombok.Data;

/** One dish as the guest has configured it, to be priced. Never carries a price. */
@Data
public class CafeQrQuoteRequest {
  /** {@code menu:<itemId>[@portion][~group=option...]} or {@code inventory:<lotId>}. */
  private String sellableRef;
  private Integer quantity;
}
