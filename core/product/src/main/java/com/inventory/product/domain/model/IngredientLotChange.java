package com.inventory.product.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Base units one throw-away or count moved on one lot (negative: taken off). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class IngredientLotChange {
  private String lotId;
  private int change;
}
