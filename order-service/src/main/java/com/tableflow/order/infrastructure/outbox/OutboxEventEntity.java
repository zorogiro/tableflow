package com.tableflow.order.infrastructure.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A row of the outbox. The relay (T10) publishes it and sets {@code sentAt}. */
@Entity
@Table(name = "outbox_event")
class OutboxEventEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long position;

  @Column(nullable = false, updatable = false)
  private UUID id;

  @Column(name = "restaurant_id", nullable = false, updatable = false)
  private UUID restaurantId;

  @Column(name = "aggregate_id", nullable = false, updatable = false)
  private UUID aggregateId;

  @Column(name = "event_type", nullable = false, updatable = false, length = 100)
  private String eventType;

  @Column(name = "event_version", nullable = false, updatable = false)
  private int eventVersion;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false, updatable = false)
  private String payload;

  @Column(name = "request_id", updatable = false, length = 64)
  private String requestId;

  @Column(name = "occurred_at", nullable = false, updatable = false)
  private Instant occurredAt;

  @Column(name = "sent_at")
  private Instant sentAt;

  protected OutboxEventEntity() {}

  OutboxEventEntity(
      UUID id,
      UUID restaurantId,
      UUID aggregateId,
      String eventType,
      int eventVersion,
      String payload,
      String requestId,
      Instant occurredAt) {
    this.id = id;
    this.restaurantId = restaurantId;
    this.aggregateId = aggregateId;
    this.eventType = eventType;
    this.eventVersion = eventVersion;
    this.payload = payload;
    this.requestId = requestId;
    this.occurredAt = occurredAt;
  }
}
