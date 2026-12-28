package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.LoyaltyPointsEntry;
import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface LoyaltyPointsRepository extends MongoRepository<LoyaltyPointsEntry, String> {
  /** One sum on the database; null when the member has no unexpired rows. */
  @Aggregation(pipeline = {
      "{ $match: { shopId: ?0, memberId: ?1, $or: [ { expiresAt: null }, { expiresAt: { $gt: ?2 } } ] } }",
      "{ $group: { _id: null, total: { $sum: '$points' } } }"
  })
  Integer unexpiredPoints(String shopId, String memberId, Instant now);

  /** Every row of one member, to work out which earning bills still hold points. */
  List<LoyaltyPointsEntry> findByShopIdAndMemberId(String shopId, String memberId);

  List<LoyaltyPointsEntry> findByShopIdAndPurchaseId(String shopId, String purchaseId);

  long countByShopIdAndMemberIdAndTypeAndCreatedAtGreaterThanEqual(
      String shopId, String memberId, LoyaltyPointsEntry.Type type, Instant from);
}
