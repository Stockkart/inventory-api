package com.inventory.common.constants;

/** Whether, and how, a supplier charged GST on a bill-level charge such as shipping. */
public enum ChargeGstMode {

  /** No GST on the charge. What every bill recorded before the choice existed is read as. */
  NONE,

  /**
   * GST at the goods' rates: the charge is shared over the item lines by taxable value and each
   * share is taxed at its line's rate. Freight a supplier bills with the goods is part of their
   * value, so this is the usual case on a tax invoice.
   */
  ITEM_RATES,

  /** GST at one stated rate, for a charge the bill taxes on its own. */
  FIXED,

  /**
   * Recorded only: the charge is not on the invoice at all. It does not change the invoice total
   * and carries no GST; it is kept against the bill for the books and for tracking (freight paid
   * to the transporter at the door, a delivery fee collected outside the tax invoice).
   */
  OFF_INVOICE
}
