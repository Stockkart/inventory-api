package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeTableOrderRepository extends MongoRepository<CafeTableOrder, String> {

  Optional<CafeTableOrder> findByShopIdAndIdempotencyKey(String shopId, String idempotencyKey);

  List<CafeTableOrder> findByGroupIdOrderByCreatedAtAsc(String groupId);

  Optional<CafeTableOrder> findByIdAndGroupId(String id, String groupId);

  Optional<CafeTableOrder> findByIdAndShopId(String id, String shopId);

  List<CafeTableOrder> findByGroupId(String groupId);

  /** The queue: one indexed read ({shopId, status, createdAt}). */
  List<CafeTableOrder> findByShopIdAndStatusInOrderByCreatedAtAsc(
      String shopId, Collection<CafeTableOrderStatus> statuses);

  List<CafeTableOrder> findByShopIdAndStatusAndUpdatedAtAfter(
      String shopId, CafeTableOrderStatus status, Instant after);

  /** One read for many sessions ({groupId, createdAt}). */
  List<CafeTableOrder> findByGroupIdIn(Collection<String> groupIds);

  /** Orders whose KOT was claimed but never finished (no bill id yet); recent only, on {shopId, status, createdAt}. */
  List<CafeTableOrder> findByShopIdAndStatusAndPurchaseIdIsNullAndCreatedAtAfter(
      String shopId, CafeTableOrderStatus status, Instant since);

  /** Sent orders whose own bill is still to be completed. */
  List<CafeTableOrder> findByShopIdAndStatusAndBillDueTrueAndCreatedAtAfter(
      String shopId, CafeTableOrderStatus status, Instant since);

  List<CafeTableOrder> findByShopIdAndStatusAndCreatedAtAfter(
      String shopId, CafeTableOrderStatus status, Instant since);
}
