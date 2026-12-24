package com.inventory.product.rest.dto.response;

import java.util.List;
import lombok.Data;

/** One recipe slot (a dish portion or an extra option) and its recipe, if any. */
@Data
public class CafeRecipeResponse {
  private String target;
  /** {@code PORTION} or {@code EXTRA}. */
  private String kind;
  private String dishName;
  private String portionName;
  private String groupName;
  private String optionName;
  /** {@code MISSING}, {@code NO_INGREDIENTS} or {@code SET}. */
  private String status;
  private boolean noIngredients;
  private List<Line> lines;

  @Data
  public static class Line {
    private String productId;
    private String name;
    private String baseUnit;
    private int quantity;
  }
}
