package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RecipeUnitsTest {

  @Test
  void gramsMillilitresAndPiecesAreAllowed() {
    for (String unit : new String[] {"GMS", "g", "GM", "gram", "GRAMS", "MLT", "ml", "PCS", "pc", "Piece", "PIECES"}) {
      assertTrue(RecipeUnits.allows(unit), unit);
    }
  }

  @Test
  void kilosLitresAndPacksAreRefused() {
    for (String unit : new String[] {"KGS", "KG", "LTR", "L", "PAC", "BOX", "BTL", "", null}) {
      assertFalse(RecipeUnits.allows(unit), String.valueOf(unit));
    }
  }
}
