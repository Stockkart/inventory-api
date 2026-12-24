package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** A recipe for one dish portion or extra option; replaces what was stored for that target. */
@Data
public class SaveCafeRecipeRequest {
  /** {@code menu:<item>[@<portion>]} or {@code extra:<group>=<option>}. */
  private String target;
  /** "No ingredients to track": then {@link #lines} must be empty. */
  private boolean noIngredients;
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    /** Whole base units (g, ml or pcs) per plate; a decimal is refused, never truncated. */
    private BigDecimal quantity;
  }
}
