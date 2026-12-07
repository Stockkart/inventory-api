package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.ShopSubscription;
import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ShopSubscriptionRepository extends MongoRepository<ShopSubscription, String> {

  List<ShopSubscription> findByShopIdIn(Collection<String> shopIds);
}
