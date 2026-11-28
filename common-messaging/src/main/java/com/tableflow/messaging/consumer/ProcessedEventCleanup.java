package com.tableflow.messaging.consumer;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Forgets events too old to be delivered again. Each batch is its own short transaction. */
class ProcessedEventCleanup {

  static final int BATCH = 1000;

  private static final Logger log = LoggerFactory.getLogger(ProcessedEventCleanup.class);

  private final JdbcProcessedEvents events;
  private final ProcessedEventsProperties properties;
  private final Clock clock;

  ProcessedEventCleanup(
      JdbcProcessedEvents events, ProcessedEventsProperties properties, Clock clock) {
    this.events = events;
    this.properties = properties;
    this.clock = clock;
  }

  /** The first run comes soon after the start, so that restarts cannot postpone it forever. */
  @Scheduled(
      initialDelayString = "PT1M",
      fixedDelayString = "${tableflow.messaging.processed-events.cleanup-interval:PT1H}")
  void removeExpired() {
    Instant before = clock.instant().minus(properties.retention());
    int total = 0;
    int removed;
    do {
      removed = events.removeBefore(before, BATCH);
      total += removed;
    } while (removed == BATCH);
    if (total > 0) {
      log.info("Removed {} processed event records", total);
    }
  }
}
