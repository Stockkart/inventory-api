package com.inventory.product.rest.dto.request;

import com.inventory.pluginengine.kot.CafeOrderType;
import java.util.List;
import lombok.Data;

/** A guest's order. Name and phone matter on the first order of a session; later ones reuse them. */
@Data
public class CafeQrPlaceOrderRequest {
  private String name;
  private String phone;
  /** Null means dine in. Ignored when the cashier edits an order. */
  private CafeOrderType orderType;
  private List<Line> lines;
  /** A shop voucher the customer chose; blank for none. */
  private String voucherCode;

  @Data
  public static class Line {
    /** {@code menu:<itemId>[@portion]} or {@code inventory:<lotId>}. Never a price. */
    private String sellableRef;
    private Integer quantity;
    private String note;
  }
}
