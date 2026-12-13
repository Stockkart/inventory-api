package com.inventory.resource.migration;

import com.inventory.resource.domain.model.TutorialResource;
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
 * Idempotent: ensures the unique {@code videoKey} index on {@code help_videos}. Automatic index
 * creation is off, so the {@code @Indexed(unique = true)} on {@link TutorialResource} is not applied
 * by itself; without this index two saves of a new key at the same moment could both insert.
 */
@Component
@Slf4j
public class HelpVideoIndexMigration {

  static final String VIDEO_KEY_INDEX = "uniq_videoKey";

  @Autowired private MongoTemplate mongoTemplate;

  @EventListener(ApplicationReadyEvent.class)
  @Order(5)
  public void run() {
    try {
      mongoTemplate
          .indexOps(TutorialResource.class)
          .ensureIndex(
              new Index().on("videoKey", Sort.Direction.ASC).unique().named(VIDEO_KEY_INDEX));
    } catch (RuntimeException e) {
      log.error("[help-video-index] failed to ensure {}: {}", VIDEO_KEY_INDEX, e.getMessage(), e);
    }
  }
}
