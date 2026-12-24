package com.inventory.product.rest.dto.response;

import java.util.List;
import lombok.Data;

/** The count sheet: ingredients the shop's recipes use, with system stock now (whole base units). */
@Data
public class CafeStockSheetResponse {
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    private String name;
    private String baseUnit;
    private long systemStock;
  }
}
