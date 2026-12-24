package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * What one dish portion or one extra option uses, in each ingredient's base unit (whole numbers
 * of g, ml or pcs). One document per shop and target; the id is {@code <shopId>|<target>} (see
 * {@link #idOf}), so two saves of one target can never make two recipes. Target grammar: {@code
 * CafeRecipeTargets}.
 */
@Data
@Document(collection = "cafe_recipes")
public class CafeRecipe {

  @Id private String id;
  private String shopId;
  /** {@code menu:<item>[@<portion>]} or {@code extra:<group>=<option>}. */
  private String target;
  /** "No ingredients to track": counts as a recipe, uses nothing. Lines are then empty. */
  private boolean noIngredients;
  private List<Line> lines;
  private Instant createdAt;
  private Instant updatedAt;
  private String updatedBy;

  /** An ingredient (a shop {@link Product}, not a lot) and its amount per plate. */
  @Data
  public static class Line {
    private String productId;
    /** Whole base units (g, ml or pcs) per plate. */
    private int quantity;
  }

  public static String idOf(String shopId, String target) {
    return shopId + "|" + target;
  }
}
