package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** A stock count: only the ingredients that were counted. */
@Data
public class SaveCafeStockCountRequest {
  /** Made by the client once per count (8-64 of A-Z a-z 0-9 _ -); a repeat is applied once. */
  private String requestId;
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    /** System stock shown when the count was entered (from the count sheet), whole base units. */
    private BigDecimal systemAtEntry;
    /** What was weighed / counted, whole base units. */
    private BigDecimal counted;
  }
}
