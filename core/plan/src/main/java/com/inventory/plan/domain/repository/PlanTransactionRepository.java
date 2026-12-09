package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.PlanTransaction;
import java.math.BigDecimal;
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

  /** True when the shop ever paid money for a plan; admin grants (amount zero) do not count. */
  boolean existsByShopIdAndAmountGreaterThan(String shopId, BigDecimal amount);

  /** As above, ignoring the transaction a given order wrote (it is already stored when its fulfilment runs). */
  boolean existsByShopIdAndAmountGreaterThanAndPaymentOrderIdNot(String shopId, BigDecimal amount, String paymentOrderId);

  boolean existsByPaymentOrderId(String paymentOrderId);

  Optional<PlanTransaction> findFirstByPaymentOrderId(String paymentOrderId);
}
