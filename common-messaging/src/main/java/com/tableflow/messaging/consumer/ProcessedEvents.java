package com.tableflow.messaging.consumer;

import java.util.UUID;

/** The events a service has handled, so that a repeated delivery changes nothing. */
public interface ProcessedEvents {

  /**
   * Records the event. Call it first, in the transaction that applies the event's effects: a
   * concurrent delivery then waits for that transaction.
   *
   * @return false if the event was recorded before, in which case its effects must not be applied
   *     again
   * @throws IllegalStateException outside a transaction
   */
  boolean markProcessed(UUID eventId, String eventType);
}
