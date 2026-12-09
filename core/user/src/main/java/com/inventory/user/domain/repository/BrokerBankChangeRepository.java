package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerBankChange;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerBankChangeRepository extends MongoRepository<BrokerBankChange, String> {

  boolean existsByBrokerIdAndStatus(String brokerId, String status);

  Optional<BrokerBankChange> findByBrokerIdAndStatus(String brokerId, String status);

  List<BrokerBankChange> findByStatusOrderByRequestedAtAsc(String status);
}
