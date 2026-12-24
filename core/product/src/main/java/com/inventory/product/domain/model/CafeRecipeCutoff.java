package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * When a shop saved its first recipe. Written once (insert only) and never changed, even when that
 * recipe is deleted: recipe deduction and its retry look only at bills sold after it, so the first
 * bill after release does not reprocess every older cafe bill. Its own collection, not a field on
 * {@link Shop}, because a stale whole-document save of the shop would erase it.
 */
@Data
@Document(collection = "cafe_recipe_cutoffs")
public class CafeRecipeCutoff {

  /** The shop id. */
  @Id private String id;
  private String shopId;
  private Instant firstRecipeAt;
}
