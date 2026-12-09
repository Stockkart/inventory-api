package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.BrokerShopLink;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerShopLinkRepository extends MongoRepository<BrokerShopLink, String> {

  Optional<BrokerShopLink> findByShopId(String shopId);
}
