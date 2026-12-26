package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.LoyaltySettings;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface LoyaltySettingsRepository extends MongoRepository<LoyaltySettings, String> {
}
