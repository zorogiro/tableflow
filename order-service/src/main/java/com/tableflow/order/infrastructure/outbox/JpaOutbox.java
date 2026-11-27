package com.tableflow.order.infrastructure.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.events.EventEnvelope;
import com.tableflow.order.application.Outbox;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes events to the outbox table. A repository, so that persistence errors are translated. */
@Repository
class JpaOutbox implements Outbox {

  private final EntityManager entityManager;
  private final ObjectMapper objectMapper;

  JpaOutbox(EntityManager entityManager, ObjectMapper objectMapper) {
    this.entityManager = entityManager;
    this.objectMapper = objectMapper;
  }

  /** Only inside the caller's transaction: on its own, an outbox row guarantees nothing. */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void append(EventEnvelope<?> event, String requestId) {
    // Changes to the aggregate are written first, taking its row lock, so that the positions
    // of one order's events follow the order of its transactions.
    entityManager.flush();
    entityManager.persist(
        new OutboxEventEntity(
            event.eventId(),
            event.restaurantId(),
            event.correlationId(),
            event.eventType(),
            event.eventVersion(),
            json(event),
            requestId,
            event.occurredAt()));
  }

  private String json(EventEnvelope<?> event) {
    try {
      return objectMapper.writeValueAsString(event);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot serialise event " + event.eventId(), e);
    }
  }
}
