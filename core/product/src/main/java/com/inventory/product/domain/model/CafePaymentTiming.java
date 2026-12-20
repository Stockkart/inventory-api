package com.inventory.product.domain.model;

/** When a QR order is paid: before the kitchen is told, or at the end of the meal. */
public enum CafePaymentTiming {
  PAY_FIRST,
  PAY_LAST
}
