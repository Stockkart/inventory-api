package com.inventory.pricing.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.inventory.pricing.service.InventoryPricingAdapter;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InventoryPricingDeliveryChargeTest {

  @Mock private InventoryPricingAdapter adapter;
  @InjectMocks private InventoryPricingImpl port;

  @Test
  void sharesReachTheAdapterUnchangedAndANullClears() {
    Map<String, BigDecimal> shares = new HashMap<>();
    shares.put("p1", new BigDecimal("47.20"));
    shares.put("p2", null);

    port.setDeliveryCharges(shares);

    verify(adapter).setDeliveryCharges(shares);
    assertEquals(new BigDecimal("47.20"), shares.get("p1"));
  }

  @Test
  void anEmptyMapTouchesNothing() {
    port.setDeliveryCharges(Map.of());

    verify(adapter, never()).setDeliveryCharges(any());
  }
}
