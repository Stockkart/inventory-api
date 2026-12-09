package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerWithdrawalRepository extends MongoRepository<BrokerWithdrawal, String> {

  boolean existsByBrokerIdAndStatus(String brokerId, BrokerWithdrawalStatus status);

  List<BrokerWithdrawal> findByBrokerIdOrderByRequestedAtDesc(String brokerId);

  List<BrokerWithdrawal> findByStatusOrderByRequestedAtAsc(BrokerWithdrawalStatus status);

  List<BrokerWithdrawal> findAllByOrderByRequestedAtDesc();
}
