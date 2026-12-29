package com.inventory.product.rest.dto.response;

import com.inventory.pluginengine.kot.CafeKotTicket;
import java.util.List;
import lombok.Data;

@Data
public class CafeQrKotResponse {
  private CafeQrCashierOrderResponse order;
  /** The tickets this press created (the frontend fetches each document and prints it). */
  private List<CafeKotTicket> tickets;
  private String purchaseId;
  /** Why the order's own bill could not be completed; null when it was, or it has none. */
  private String billError;
}
