package com.inventory.resource.migration;

import com.inventory.resource.domain.model.BrokerCourseProgress;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/**
 * Idempotent: ensures the unique {@code brokerId} index on {@code broker_course_progress}, so a
 * broker has one progress document even when two tabs write their first tick at the same moment.
 * Automatic index creation is off.
 */
@Component
@Slf4j
public class BrokerCourseIndexMigration {

  static final String BROKER_ID_INDEX = "uniq_brokerId";

  @Autowired private MongoTemplate mongoTemplate;

  @EventListener(ApplicationReadyEvent.class)
  @Order(5)
  public void run() {
    try {
      mongoTemplate
          .indexOps(BrokerCourseProgress.class)
          .ensureIndex(
              new Index().on("brokerId", Sort.Direction.ASC).unique().named(BROKER_ID_INDEX));
    } catch (RuntimeException e) {
      log.error("[broker-course-index] failed to ensure {}: {}", BROKER_ID_INDEX, e.getMessage(), e);
    }
  }
}
