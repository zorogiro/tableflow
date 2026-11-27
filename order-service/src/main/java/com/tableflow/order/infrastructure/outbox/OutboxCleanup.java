package com.tableflow.order.infrastructure.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.function.IntSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Removes published events and old idempotency records. Each batch is its own short transaction.
 * The first run comes soon after the start, so that frequent restarts cannot postpone it forever.
 */
@Component
class OutboxCleanup {

  static final int BATCH = 1000;

  private static final String FIRST_RUN_AFTER = "PT1M";
  private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

  private final OutboxRows rows;
  private final JdbcTemplate jdbc;
  private final OutboxProperties properties;
  private final Clock clock;

  OutboxCleanup(OutboxRows rows, JdbcTemplate jdbc, OutboxProperties properties, Clock clock) {
    this.rows = rows;
    this.jdbc = jdbc;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(
      initialDelayString = FIRST_RUN_AFTER,
      fixedDelayString = "${tableflow.outbox.cleanup-interval}")
  void removePublishedEvents() {
    Instant before = expiry();
    report("published events", inBatches(() -> rows.deleteSentBefore(before, BATCH)));
  }

  @Scheduled(
      initialDelayString = FIRST_RUN_AFTER,
      fixedDelayString = "${tableflow.outbox.cleanup-interval}")
  void removeIdempotencyRecords() {
    Instant before = expiry();
    report("idempotency records", inBatches(() -> deleteKeysBefore(before)));
  }

  private Instant expiry() {
    return clock.instant().minus(properties.retention());
  }

  private int deleteKeysBefore(Instant before) {
    return jdbc.update(
        """
        delete from order_idempotency
         where ctid = any (array(select ctid from order_idempotency
                                  where created_at < ?
                                  order by created_at
                                  limit ?
                                    for update skip locked))
        """,
        Timestamp.from(before),
        BATCH);
  }

  private static void report(String what, int removed) {
    if (removed > 0) {
      log.info("Removed {} {}", removed, what);
    }
  }

  private static int inBatches(IntSupplier deleteBatch) {
    int total = 0;
    int removed;
    do {
      removed = deleteBatch.getAsInt();
      total += removed;
    } while (removed == BATCH);
    return total;
  }
}
