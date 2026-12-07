package com.inventory.product.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.user.api.port.ShopDirectoryPort.ShopSummary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ShopDirectoryPortImplTest {

  @Mock private ShopRepository shopRepository;
  @InjectMocks private ShopDirectoryPortImpl port;

  private static Shop shop(String id, String name, String status, boolean active) {
    Shop s = new Shop();
    s.setShopId(id);
    s.setName(name);
    s.setStatus(status);
    s.setActive(active);
    return s;
  }

  @Test
  void returnsNameStateActiveForKnownIds() {
    when(shopRepository.findDirectoryFieldsByShopIdIn(Set.of("S1", "S9")))
        .thenReturn(List.of(shop("S1", "Kuber Pharma", "APPROVED", true)));

    Map<String, ShopSummary> result = port.shops(Set.of("S1", "S9"));

    assertEquals(new ShopSummary("S1", "Kuber Pharma", "APPROVED", true), result.get("S1"));
    assertNull(result.get("S9"));
  }

  @Test
  void emptyInputReadsNothing() {
    assertTrue(port.shops(null).isEmpty());
    assertTrue(port.shops(Set.of()).isEmpty());
    verify(shopRepository, never()).findDirectoryFieldsByShopIdIn(anyCollection());
  }

  @Test
  void nullNameDoesNotThrow() {
    when(shopRepository.findDirectoryFieldsByShopIdIn(Set.of("S2")))
        .thenReturn(List.of(shop("S2", null, "PENDING", false)));

    assertEquals(new ShopSummary("S2", null, "PENDING", false), port.shops(Set.of("S2")).get("S2"));
  }
}
