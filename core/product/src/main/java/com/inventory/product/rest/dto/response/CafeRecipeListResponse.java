package com.inventory.product.rest.dto.response;

import java.util.List;
import lombok.Data;

/** The Recipes page: every dish portion and extra option in menu order, with its status. */
@Data
public class CafeRecipeListResponse {
  private List<CafeRecipeResponse> entries;
  /** Slots with no recipe (whatever the filter). */
  private int missingCount;
}
