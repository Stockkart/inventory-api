package com.inventory.product.service.api;

import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.user.api.port.ShopDirectoryPort;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link ShopDirectoryPort} for the admin Users audit page: name, status and active flag of a
 * batch of shops, read in one projected query. Product owns shops and implements user's port here
 * (module-boundaries B6).
 */
@Component
public class ShopDirectoryPortImpl implements ShopDirectoryPort {

  private final ShopRepository shopRepository;

  public ShopDirectoryPortImpl(ShopRepository shopRepository) {
    this.shopRepository = shopRepository;
  }

  @Override
  public Map<String, ShopSummary> shops(Collection<String> shopIds) {
    Map<String, ShopSummary> result = new HashMap<>();
    if (shopIds == null || shopIds.isEmpty()) {
      return result;
    }
    for (Shop shop : shopRepository.findDirectoryFieldsByShopIdIn(shopIds)) {
      result.put(shop.getShopId(),
          new ShopSummary(shop.getShopId(), shop.getName(), shop.getStatus(), shop.isActive()));
    }
    return result;
  }
}
