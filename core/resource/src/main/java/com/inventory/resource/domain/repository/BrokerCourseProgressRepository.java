package com.inventory.resource.domain.repository;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerCourseProgressRepository
    extends MongoRepository<BrokerCourseProgress, String>, BrokerCourseProgressRepositoryCustom {

  Optional<BrokerCourseProgress> findFirstByBrokerId(String brokerId);

  /** Every broker with progress, newest activity first. */
  List<BrokerCourseProgress> findAllByOrderByUpdatedAtDesc();
}
