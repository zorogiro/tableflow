package com.tableflow.messaging.consumer;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Processed events in the table {@code processed_event} of the service's own database. Plain JDBC,
 * so that it joins a JPA transaction on the same data source.
 */
class JdbcProcessedEvents implements ProcessedEvents {

  private final JdbcTemplate jdbc;
  private final Clock clock;

  JdbcProcessedEvents(JdbcTemplate jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public boolean markProcessed(UUID eventId, String eventType) {
    // Committed on its own, the mark would hide an event whose effects then failed.
    // A transaction on another data source would not count.
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.hasResource(
            Objects.requireNonNull(jdbc.getDataSource()))) {
      throw new IllegalStateException(
          "A processed event is recorded in the transaction of its effects");
    }
    return jdbc.update(
            """
            insert into processed_event (event_id, event_type, processed_at) values (?, ?, ?)
                on conflict (event_id) do nothing
            """,
            eventId,
            eventType,
            Timestamp.from(clock.instant()))
        == 1;
  }

  /** Removes at most {@code limit} records made before {@code before}. */
  int removeBefore(Instant before, int limit) {
    return jdbc.update(
        """
        delete from processed_event
         where event_id = any (array(select event_id from processed_event
                                      where processed_at < ?
                                      order by processed_at
                                      limit ?
                                        for update skip locked))
        """,
        Timestamp.from(before),
        limit);
  }
}
