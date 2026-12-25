package com.inventory.user.api;

/**
 * The customer a cart, quotation or estimate is billed to. A bill never replaces a saved email or
 * phone; the flags say that one typed on the bill differs from the saved one and was not kept.
 */
public record PurchaseCustomer(String customerId, boolean emailNotSaved, boolean phoneNotSaved) {}
