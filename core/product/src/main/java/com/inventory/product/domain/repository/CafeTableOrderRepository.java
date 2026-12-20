package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeTableOrderRepository extends MongoRepository<CafeTableOrder, String> {

  Optional<CafeTableOrder> findByShopIdAndIdempotencyKey(String shopId, String idempotencyKey);

  List<CafeTableOrder> findByGroupIdOrderByCreatedAtAsc(String groupId);

  Optional<CafeTableOrder> findByIdAndGroupId(String id, String groupId);

  long countByGroupIdAndStatusIn(String groupId, Collection<CafeTableOrderStatus> statuses);

  long countByTableIdAndStatusIn(String tableId, Collection<CafeTableOrderStatus> statuses);
}
