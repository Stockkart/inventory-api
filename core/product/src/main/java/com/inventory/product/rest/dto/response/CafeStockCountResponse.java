package com.inventory.product.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.Data;

/** A saved stock count. {@code loss} < 0 is extra found; {@code applied} is what stock moved. */
@Data
public class CafeStockCountResponse {
  private String id;
  private String userId;
  private Instant countedAt;
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    private String productName;
    private String baseUnit;
    private int systemAtEntry;
    private long systemAtSave;
    private int counted;
    private int loss;
    private int applied;
  }
}
