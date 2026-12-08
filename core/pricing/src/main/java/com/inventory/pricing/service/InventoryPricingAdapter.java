package com.inventory.pricing.service;

import com.inventory.pricing.rest.dto.request.PricingCreateCommand;
import com.inventory.pricing.rest.dto.request.PricingUpdateCommand;
import com.inventory.pricing.rest.dto.response.PricingReadDto;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Adapter interface for inventory pricing operations.
 * Product module depends on this interface only, not on pricing internals.
 */
public interface InventoryPricingAdapter {

  /** Find pricing by ID. Returns empty if not found. */
  Optional<PricingReadDto> findById(String pricingId);

  /** Find pricing by IDs. Returns map of pricingId -> PricingReadDto. */
  Map<String, PricingReadDto> findByIdIn(List<String> pricingIds);

  /** Create pricing and return the new pricing ID. */
  String create(PricingCreateCommand command);

  /** Update pricing by ID. {@code userId} is checked for the grant to edit generated rates. */
  void update(String pricingId, PricingUpdateCommand command, String userId);

  /** Set only the delivery-charge share of each pricing; a null value clears it. */
  void setDeliveryCharges(Map<String, BigDecimal> deliveryChargeByPricingId);
}
