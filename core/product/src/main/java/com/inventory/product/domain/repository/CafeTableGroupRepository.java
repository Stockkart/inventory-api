package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeTableGroupRepository extends MongoRepository<CafeTableGroup, String> {

  boolean existsByShopIdAndTableIdAndStatus(
      String shopId, String tableId, CafeTableGroupStatus status);
}
