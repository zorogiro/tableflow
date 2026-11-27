package com.tableflow.order.infrastructure.outbox;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The relay's view of the outbox table. It deliberately reads across restaurants: it moves events
 * and shows them to no user (CLAUDE.md rule 5 concerns access to tenant data).
 */
@Repository
class OutboxRows {

  /**
   * For each order, only its oldest unsent row, so that a later event cannot overtake an earlier
   * one, even with several relays; a row waiting for its next attempt, or of a topic left out,
   * therefore holds back its successors. Rows another relay holds are skipped. Topic names contain
   * no comma, so a list of them travels as one string.
   *
   * <p>The subquery is evaluated per candidate row and the ordered scan stops at the limit. With
   * stale statistics PostgreSQL may answer it from the position index, which costs more only for
   * rows far back in the queue.
   */
  private static final String CLAIM =
      """
      select o.position, o.id, o.aggregate_id, o.event_type, o.payload::text as payload,
             o.request_id, o.attempts
        from outbox_event o
       where o.sent_at is null
         and (o.next_attempt_at is null or o.next_attempt_at <= ?)
         and o.event_type <> all (string_to_array(?, ','))
         and o.position = (select min(head.position)
                             from outbox_event head
                            where head.aggregate_id = o.aggregate_id
                              and head.sent_at is null)
       order by o.position
       limit ?
         for update of o skip locked
      """;

  private final JdbcTemplate jdbc;

  OutboxRows(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * An event waiting to be published.
   *
   * @param attempts how often publishing it has failed
   */
  record Pending(
      long position,
      UUID eventId,
      UUID aggregateId,
      String eventType,
      String payload,
      String requestId,
      int attempts) {}

  /** A failed row and the earliest time to try it again. */
  record Deferred(Pending row, Instant nextAttempt) {}

  /**
   * Lets the current transaction stay idle for up to {@code limit} while it waits for the broker,
   * whatever the connection's usual limit.
   */
  void allowIdleFor(Duration limit) {
    jdbc.queryForObject(
        "select set_config('idle_in_transaction_session_timeout', ?, true)",
        String.class,
        String.valueOf(limit.toMillis()));
  }

  /**
   * Locks the returned rows until the current transaction ends.
   *
   * @param leftOut event types, which are the topic names, to pass over
   */
  List<Pending> claim(int limit, Instant now, Set<String> leftOut) {
    return jdbc.query(
        CLAIM,
        (row, number) ->
            new Pending(
                row.getLong("position"),
                row.getObject("id", UUID.class),
                row.getObject("aggregate_id", UUID.class),
                row.getString("event_type"),
                row.getString("payload"),
                row.getString("request_id"),
                row.getInt("attempts")),
        Timestamp.from(now),
        String.join(",", leftOut),
        limit);
  }

  void markSent(List<Pending> rows, Instant now) {
    jdbc.batchUpdate(
        "update outbox_event set sent_at = ? where position = ?",
        rows.stream().map(row -> new Object[] {Timestamp.from(now), row.position()}).toList());
  }

  void markFailed(List<Deferred> rows) {
    jdbc.batchUpdate(
        "update outbox_event set attempts = attempts + 1, next_attempt_at = ? where position = ?",
        rows.stream()
            .map(
                deferred ->
                    new Object[] {
                      Timestamp.from(deferred.nextAttempt()), deferred.row().position()
                    })
            .toList());
  }

  long countUnsent() {
    return jdbc.queryForObject(
        "select count(*) from outbox_event where sent_at is null", Long.class);
  }

  /** When the first-written unsent event occurred; one index probe, however long the backlog. */
  Optional<Instant> oldestUnsent() {
    return jdbc
        .query(
            """
            select occurred_at from outbox_event
             where sent_at is null
             order by position
             limit 1
            """,
            (row, number) -> row.getTimestamp("occurred_at").toInstant())
        .stream()
        .findFirst();
  }

  /**
   * Removes at most {@code limit} rows published before {@code before}; unsent rows stay. Rows
   * another instance is removing are skipped.
   */
  int deleteSentBefore(Instant before, int limit) {
    return jdbc.update(
        """
        delete from outbox_event
         where position = any (array(select position from outbox_event
                                      where sent_at < ?
                                      order by sent_at
                                      limit ?
                                        for update skip locked))
        """,
        Timestamp.from(before),
        limit);
  }
}
