package com.tableflow.order.infrastructure.persistence;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Removes old idempotency records. Each batch is its own short transaction. The first run comes
 * soon after the start, so that frequent restarts cannot postpone it forever.
 */
@Component
@EnableScheduling
@EnableConfigurationProperties(IdempotencyProperties.class)
class IdempotencyCleanup {

  static final int BATCH = 1000;

  private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanup.class);

  private final JdbcTemplate jdbc;
  private final IdempotencyProperties properties;
  private final Clock clock;

  IdempotencyCleanup(JdbcTemplate jdbc, IdempotencyProperties properties, Clock clock) {
    this.jdbc = jdbc;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(
      initialDelayString = "PT1M",
      fixedDelayString = "${tableflow.idempotency.cleanup-interval}")
  void removeExpired() {
    Instant before = clock.instant().minus(properties.retention());
    int total = 0;
    int removed;
    do {
      removed = deleteBefore(before);
      total += removed;
    } while (removed == BATCH);
    if (total > 0) {
      log.info("Removed {} idempotency records", total);
    }
  }

  private int deleteBefore(Instant before) {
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
}
