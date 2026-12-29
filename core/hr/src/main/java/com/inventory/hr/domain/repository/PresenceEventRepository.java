package com.inventory.hr.domain.repository;

import com.inventory.hr.domain.model.PresenceEvent;
import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.repository.Meta;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

/**
 * Away alerts events ({@code hr_presence_events}); indexes unique {@code (shopId, eventId)},
 * {@code (shopId, employeeId, at)} and the job's partial {@code (at)} on unalerted LEFT events.
 */
public interface PresenceEventRepository extends MongoRepository<PresenceEvent, String> {

  /** One employee's events with {@code from <= at < to}, oldest first. */
  @Meta(maxExecutionTimeMs = 3000)
  @Query(value = "{ 'shopId': ?0, 'employeeId': ?1, 'at': { $gte: ?2, $lt: ?3 } }",
      sort = "{ 'at': 1 }")
  List<PresenceEvent> findRange(String shopId, String employeeId, Instant from, Instant to);
}
