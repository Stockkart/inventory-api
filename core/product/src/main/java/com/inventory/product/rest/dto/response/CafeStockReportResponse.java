package com.inventory.product.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.Data;

/**
 * Per ingredient between two counts (after the opening count, up to and including the closing
 * one), whole base units. {@code loss} sums every count in that window; negative = found extra.
 */
@Data
public class CafeStockReportResponse {
  private String fromCountId;
  private String toCountId;
  private Instant from;
  private Instant to;
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    private String name;
    private String baseUnit;
    /** Counted at the opening count; null when it was not counted then. */
    private Integer openingCounted;
    /** Counted at the closing count; null when it was not counted then. */
    private Integer closingCounted;
    private int received;
    /** What the recipes of the bills sold in the window asked for. */
    private int recipeEstimate;
    private int thrownAway;
    private int loss;
  }
}
