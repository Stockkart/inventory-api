package com.inventory.product.rest.dto.response;

import java.util.List;
import lombok.Data;

/** Orders already sent to the kitchen, from the last 24 hours. */
@Data
public class CafeQrKitchenResponse {
  private List<CafeQrCashierOrderResponse> cooking;
  private List<CafeQrCashierOrderResponse> delivered;
}
