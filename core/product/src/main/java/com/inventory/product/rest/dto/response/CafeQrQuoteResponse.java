package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** The API's own figures for one configured dish, so the guest's phone never adds or multiplies. */
@Data
public class CafeQrQuoteResponse {
  private String name;
  /** Portion or item price plus the chosen extras. */
  private BigDecimal unitPrice;
  private BigDecimal lineTotal;
  private List<Extra> extras;

  @Data
  public static class Extra {
    private String name;
    private BigDecimal price;
  }
}
