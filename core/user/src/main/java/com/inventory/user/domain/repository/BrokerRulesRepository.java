package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerRules;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerRulesRepository extends MongoRepository<BrokerRules, String> {

  Optional<BrokerRules> findByBrokerId(String brokerId);

  List<BrokerRules> findByBrokerIdIn(Collection<String> brokerIds);
}
