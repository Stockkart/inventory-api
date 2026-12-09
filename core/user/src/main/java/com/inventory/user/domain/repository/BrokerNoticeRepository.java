package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerNotice;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerNoticeRepository extends MongoRepository<BrokerNotice, String> {

  List<BrokerNotice> findByBrokerIdOrderByCreatedAtDesc(String brokerId);
}
