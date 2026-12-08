package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerSession;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerSessionRepository extends MongoRepository<BrokerSession, String> {

  Optional<BrokerSession> findByTokenHash(String tokenHash);

  void deleteByBrokerId(String brokerId);

  void deleteByBrokerIdAndIdNot(String brokerId, String keepSessionId);
}
