package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.LoyaltyMembership;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface LoyaltyMembershipRepository extends MongoRepository<LoyaltyMembership, String> {
  Optional<LoyaltyMembership> findByShopIdAndPhone(String shopId, String phone);

  boolean existsByShopIdAndPhone(String shopId, String phone);

  boolean existsByShopIdAndEmail(String shopId, String email);
}
