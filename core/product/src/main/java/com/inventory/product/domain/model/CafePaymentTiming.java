package com.inventory.product.domain.model;

/**
 * When a QR order is paid: before the kitchen is told, at the end of the meal, or whenever the guest
 * likes (PAY_ANY: orders go to the kitchen unpaid, and the guest may still say they paid before).
 */
public enum CafePaymentTiming {
  PAY_FIRST,
  PAY_LAST,
  PAY_ANY
}
