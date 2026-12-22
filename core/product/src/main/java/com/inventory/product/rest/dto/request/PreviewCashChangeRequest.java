package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import lombok.Data;

/** The cash leg on screen and what the customer handed over, for the live Amount Refund line. */
@Data
public class PreviewCashChangeRequest {
  private BigDecimal cashDue;
  private BigDecimal cashReceived;
}
