package com.inventory.resource.domain.repository;

import com.inventory.resource.domain.model.BrokerCourseSection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BrokerCourseSectionRepository extends MongoRepository<BrokerCourseSection, String> {

  /** Every section in the order shown; the id breaks a tie so the order is stable. */
  List<BrokerCourseSection> findAllByOrderBySortOrderAscIdAsc();
}
