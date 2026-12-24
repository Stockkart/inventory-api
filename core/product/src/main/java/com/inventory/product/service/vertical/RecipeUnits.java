package com.inventory.product.service.vertical;

import java.util.Locale;
import java.util.Set;

/**
 * Base units a recipe line may use. Stock counts are whole numbers in the base unit, so only a
 * unit small enough to hold a recipe amount works: grams, millilitres or pieces. Buying in kg / L
 * stays possible through the pack factor ("g, sold in packs of 1000").
 */
public final class RecipeUnits {

  private static final Set<String> ALLOWED = Set.of(
      "GMS", "G", "GM", "GRAM", "GRAMS", "MLT", "ML", "PCS", "PC", "PIECE", "PIECES");

  private RecipeUnits() {}

  public static boolean allows(String baseUnit) {
    return baseUnit != null && ALLOWED.contains(baseUnit.trim().toUpperCase(Locale.ROOT));
  }
}
