package com.tableflow.events;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * What every event carries (docs/events.md). The payload type is fixed by {@code eventType} and
 * {@code eventVersion}; no class name travels on the wire.
 *
 * @param eventId unique per event; consumers use it to ignore duplicates
 * @param occurredAt when the change happened, UTC
 * @param restaurantId the tenant
 * @param correlationId the order the event belongs to, and the Kafka key
 */
public record EventEnvelope<T>(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    UUID restaurantId,
    UUID correlationId,
    T payload) {

  public EventEnvelope {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(restaurantId, "restaurantId");
    Objects.requireNonNull(correlationId, "correlationId");
    Objects.requireNonNull(payload, "payload");
    if (eventType.isBlank() || eventVersion < 1) {
      throw new IllegalArgumentException("An event needs a type and a version of at least 1");
    }
  }
}
