package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The owner's answer to one recipe suggestion line: one recipe's amount of one ingredient, for the
 * window that ends at {@code countId} (the ingredient's closing count). The id is {@code
 * <shopId>|<countId>|<target>|<productId>} ({@link #idOf}), so a newer count of the ingredient
 * starts a new window in which the line can be suggested again.
 */
@Data
@Document(collection = "cafe_recipe_suggestion_marks")
public class CafeRecipeSuggestionMark {

  public enum Action { ACCEPTED, IGNORED }

  @Id private String id;
  private String shopId;
  /** The closing count of the window the suggestion was measured on. */
  private String countId;
  /** The recipe: {@code menu:<item>[@<portion>]} or {@code extra:<group>=<option>}. */
  private String target;
  /** The ingredient. */
  private String productId;
  private Action action;
  /** The amount written, for an accept. */
  private Integer suggested;
  /** The recipe's {@code updatedAt} the accept wrote, so that change is not read as a manual edit. */
  private Instant recipeUpdatedAt;
  private String userId;
  private Instant at;

  public static String idOf(String shopId, String countId, String target, String productId) {
    return shopId + "|" + countId + "|" + target + "|" + productId;
  }
}
