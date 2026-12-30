package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.PhoneScannerSession;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface PhoneScannerSessionRepository extends MongoRepository<PhoneScannerSession, String> {

  Optional<PhoneScannerSession> findByIdAndShopId(String id, String shopId);

  Optional<PhoneScannerSession> findByDeviceTokenHash(String deviceTokenHash);
}
