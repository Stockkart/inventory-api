package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.ShopCreditEntry;
import java.time.Instant;
import com.inventory.plan.domain.model.ShopCreditSource;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface ShopCreditEntryRepository extends MongoRepository<ShopCreditEntry, String> {

  List<ShopCreditEntry> findByShopIdOrderByCreatedAtDesc(String shopId, Pageable page);

  /** A shop's whole ledger, newest first. */
  List<ShopCreditEntry> findByShopIdOrderByCreatedAtDesc(String shopId);

  boolean existsByReferenceId(String referenceId);

  @Query("{ 'createdAt': { $gte: ?0, $lt: ?1 } }")
  List<ShopCreditEntry> findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(Instant from, Instant to);
  boolean existsByShopIdAndReferenceId(String shopId, String referenceId);

  /** Ledger rows of one kind written for one order (or other source) of a shop. */
  long countByShopIdAndSourceIdAndSource(String shopId, String sourceId, ShopCreditSource source);

  /** The latest ledger row of one kind for one order (or other source) of a shop. */
  Optional<ShopCreditEntry> findFirstByShopIdAndSourceIdAndSourceOrderByCreatedAtDesc(String shopId, String sourceId,
      ShopCreditSource source);
}
