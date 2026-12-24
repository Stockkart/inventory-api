package com.inventory.product.rest.dto.request;

import lombok.Data;

/** Accept or ignore one recipe line of a suggestion: the ingredient's closing count, the recipe and the ingredient. */
@Data
public class CafeRecipeSuggestionActionRequest {
  private String countId;
  private String target;
  private String productId;
}
