package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.LoyaltyPointsEntry;
import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface LoyaltyPointsRepository extends MongoRepository<LoyaltyPointsEntry, String> {
  List<LoyaltyPointsEntry> findByShopIdAndMemberId(String shopId, String memberId);

  List<LoyaltyPointsEntry> findByShopIdAndPurchaseId(String shopId, String purchaseId);

  long countByShopIdAndMemberIdAndTypeAndCreatedAtGreaterThanEqual(
      String shopId, String memberId, LoyaltyPointsEntry.Type type, Instant from);
}
