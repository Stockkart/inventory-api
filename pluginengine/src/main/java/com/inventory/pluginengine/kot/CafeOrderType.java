package com.inventory.pluginengine.kot;

/** Whether an order is eaten at the cafe or packed to go. Prints on the KOT for take away only. */
public enum CafeOrderType {
  DINE_IN,
  TAKE_AWAY;

  /** Orders, punches and tickets from before order types carry none: they are dine in. */
  public static CafeOrderType orDineIn(CafeOrderType type) {
    return type == null ? DINE_IN : type;
  }
}
