package com.tableflow.messaging.outbox;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Removes published events. Each batch is its own short transaction. The first run comes soon after
 * the start, so that frequent restarts cannot postpone it forever.
 */
class OutboxCleanup {

  static final int BATCH = 1000;

  private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

  private final OutboxRows rows;
  private final OutboxProperties properties;
  private final Clock clock;

  OutboxCleanup(OutboxRows rows, OutboxProperties properties, Clock clock) {
    this.rows = rows;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${tableflow.outbox.cleanup-interval}")
  void removePublishedEvents() {
    Instant before = clock.instant().minus(properties.retention());
    int total = 0;
    int removed;
    do {
      removed = rows.deleteSentBefore(before, BATCH);
      total += removed;
    } while (removed == BATCH);
    if (total > 0) {
      log.info("Removed {} published events", total);
    }
  }
}
