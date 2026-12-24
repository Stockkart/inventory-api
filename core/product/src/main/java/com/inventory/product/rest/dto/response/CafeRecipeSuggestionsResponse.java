package com.inventory.product.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.Data;

/**
 * Recipe amount suggestions, one per ingredient whose real use between its two latest counts is
 * more than 15% off what its recipes asked for. Whole base units. Never applied on their own.
 */
@Data
public class CafeRecipeSuggestionsResponse {
  private List<Suggestion> suggestions;

  @Data
  public static class Suggestion {
    private String productId;
    private String name;
    private String baseUnit;
    private String openingCountId;
    /** Accept and ignore name this count. */
    private String closingCountId;
    private Instant from;
    private Instant to;
    /** Opening + received ± corrections - closing - thrown away - direct sales - vendor returns. */
    private long realUse;
    /** What the recipes asked for (deducted + shortfall). */
    private long expected;
    /** realUse / expected, 2 dp. */
    private double ratio;
    private long plates;
    /** Recipes that use the ingredient. */
    private int recipeCount;
    /** "Potato is used in 3 recipes; the gap may come from any of them"; null for one recipe. */
    private String note;
    private List<Line> lines;
  }

  @Data
  public static class Line {
    private String target;
    private String kind;
    private String dishName;
    private String portionName;
    private String groupName;
    private String optionName;
    private int current;
    private int suggested;
  }
}
