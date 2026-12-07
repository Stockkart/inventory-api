package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.PlanTransaction;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public interface PlanTransactionRepository extends MongoRepository<PlanTransaction, String> {

  List<PlanTransaction> findByShopId(String shopId, Sort sort);

  List<PlanTransaction> findByShopIdIn(Collection<String> shopIds);

  @Query("{ 'createdAt': { $gte: ?0, $lt: ?1 } }")
  List<PlanTransaction> findByCreatedAtInRange(Instant from, Instant to);

  @Query("{ 'refundedAt': { $gte: ?0, $lt: ?1 } }")
  List<PlanTransaction> findByRefundedAtInRange(Instant from, Instant to);

  boolean existsByPaymentOrderId(String paymentOrderId);

  Optional<PlanTransaction> findFirstByPaymentOrderId(String paymentOrderId);
}
