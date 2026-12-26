package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.LoyaltyAccount;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface LoyaltyAccountRepository extends MongoRepository<LoyaltyAccount, String> {
  Optional<LoyaltyAccount> findByEmail(String email);
}
