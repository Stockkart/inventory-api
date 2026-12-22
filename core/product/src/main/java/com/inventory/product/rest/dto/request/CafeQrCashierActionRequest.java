package com.inventory.product.rest.dto.request;

import lombok.Data;

/** Small bodies of the cashier actions: reject (reason), move (groupId), merge (groupId). */
@Data
public class CafeQrCashierActionRequest {
  private String reason;
  /** Move: the group the order goes to. Merge: the group this one is merged into. */
  private String groupId;
}
