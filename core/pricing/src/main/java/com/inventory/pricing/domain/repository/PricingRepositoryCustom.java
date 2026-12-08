package com.inventory.pricing.domain.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Custom repository fragment for queries Spring Data Mongo cannot derive from method names.
 * Implemented by {@link PricingRepositoryImpl}, which Spring Data picks up by naming convention.
 */
public interface PricingRepositoryCustom {

  /**
   * Returns the distinct named-rate names ({@code rates.name}) used across all pricing documents
   * of the given shop, sorted case-insensitively for a stable order. Null and blank names are
   * excluded.
   */
  List<String> findDistinctRateNamesByShopId(String shopId);

  /**
   * Sets only {@code deliveryCharge} (and {@code updatedAt}) on each pricing, so a price edit made
   * at the same moment is never overwritten. A null value clears it; an unknown id is ignored.
   */
  void setDeliveryCharges(Map<String, BigDecimal> deliveryChargeByPricingId);
}
