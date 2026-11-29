package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.ShopCreditEntry;
import com.inventory.plan.domain.model.ShopCreditSource;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ShopCreditEntryRepository extends MongoRepository<ShopCreditEntry, String> {

  List<ShopCreditEntry> findByShopIdOrderByCreatedAtDesc(String shopId, Pageable page);

  boolean existsByReferenceId(String referenceId);

  boolean existsByShopIdAndReferenceId(String shopId, String referenceId);

  /** Ledger rows of one kind written for one order (or other source) of a shop. */
  long countByShopIdAndSourceIdAndSource(String shopId, String sourceId, ShopCreditSource source);

  /** The latest ledger row of one kind for one order (or other source) of a shop. */
  Optional<ShopCreditEntry> findFirstByShopIdAndSourceIdAndSourceOrderByCreatedAtDesc(String shopId, String sourceId,
      ShopCreditSource source);
}
