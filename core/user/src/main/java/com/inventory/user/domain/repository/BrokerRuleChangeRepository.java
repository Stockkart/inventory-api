package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerRuleChange;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerRuleChangeRepository extends MongoRepository<BrokerRuleChange, String> {

  List<BrokerRuleChange> findByBrokerIdOrderByAtDesc(String brokerId);
}
