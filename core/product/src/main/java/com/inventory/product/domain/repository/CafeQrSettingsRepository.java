package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeQrSettings;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeQrSettingsRepository extends MongoRepository<CafeQrSettings, String> {}
