package com.tableflow.messaging.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.events.EventEnvelope;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes events to the outbox table, on the connection of the caller's transaction. */
class JdbcOutbox implements Outbox {

  private static final String INSERT =
      """
      insert into outbox_event
          (id, restaurant_id, aggregate_id, event_type, event_version, payload, request_id,
           occurred_at)
      values (?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)
      """;

  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;
  private final PendingChanges pendingChanges;

  private final PublishedTopics published;

  JdbcOutbox(
      JdbcTemplate jdbc,
      ObjectMapper objectMapper,
      PendingChanges pendingChanges,
      PublishedTopics published) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
    this.pendingChanges = pendingChanges;
    this.published = published;
  }

  /** Only inside the caller's transaction: on its own, an outbox row guarantees nothing. */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void append(EventEnvelope<?> event, String requestId) {
    // An undeclared topic is never created: the row would wait forever and hold back its order.
    if (!published.names().contains(event.eventType())) {
      throw new IllegalStateException(
          "%s is not among the topics this service publishes".formatted(event.eventType()));
    }
    pendingChanges.flush();
    jdbc.update(
        INSERT,
        event.eventId(),
        event.restaurantId(),
        event.correlationId(),
        event.eventType(),
        event.eventVersion(),
        json(event),
        requestId,
        Timestamp.from(event.occurredAt()));
  }

  private String json(EventEnvelope<?> event) {
    try {
      return objectMapper.writeValueAsString(event);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot serialise event " + event.eventId(), e);
    }
  }
}
