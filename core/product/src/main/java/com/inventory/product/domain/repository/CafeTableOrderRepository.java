package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeTableOrder;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeTableOrderRepository extends MongoRepository<CafeTableOrder, String> {

  Optional<CafeTableOrder> findByShopIdAndIdempotencyKey(String shopId, String idempotencyKey);

  List<CafeTableOrder> findByGroupIdOrderByCreatedAtAsc(String groupId);

  Optional<CafeTableOrder> findByIdAndGroupId(String id, String groupId);
}
