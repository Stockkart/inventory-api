package com.inventory.pluginengine.menu;

/**
 * The mark a dish carries on the menu. {@link #NONE} is never stored: a save sends it to clear a
 * mark, and the server turns it into null.
 */
public enum FoodType {
  VEG,
  EGG,
  NON_VEG,
  NONE
}
